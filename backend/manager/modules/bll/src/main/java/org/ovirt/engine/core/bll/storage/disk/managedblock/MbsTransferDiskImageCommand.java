package org.ovirt.engine.core.bll.storage.disk.managedblock;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import javax.inject.Inject;

import org.ovirt.engine.core.bll.NonTransactiveCommandAttribute;
import org.ovirt.engine.core.bll.context.CommandContext;
import org.ovirt.engine.core.bll.storage.disk.image.TransferDiskImageCommand;
import org.ovirt.engine.core.bll.validator.storage.DiskImagesValidator;
import org.ovirt.engine.core.bll.validator.storage.DiskValidator;
import org.ovirt.engine.core.bll.validator.storage.ManagedBlockStorageDomainValidator;
import org.ovirt.engine.core.bll.validator.storage.StorageDomainValidator;
import org.ovirt.engine.core.common.action.ActionReturnValue;
import org.ovirt.engine.core.common.action.ActionType;
import org.ovirt.engine.core.common.action.ConnectManagedBlockStorageDeviceCommandParameters;
import org.ovirt.engine.core.common.action.DisconnectManagedBlockStorageDeviceParameters;
import org.ovirt.engine.core.common.action.TransferDiskImageParameters;
import org.ovirt.engine.core.common.businessentities.VDS;
import org.ovirt.engine.core.common.businessentities.storage.Disk;
import org.ovirt.engine.core.common.businessentities.storage.DiskImage;
import org.ovirt.engine.core.common.businessentities.storage.DiskImageDynamic;
import org.ovirt.engine.core.common.businessentities.storage.ImageStatus;
import org.ovirt.engine.core.common.businessentities.storage.ImageTransfer;
import org.ovirt.engine.core.common.businessentities.storage.ImageTransferPhase;
import org.ovirt.engine.core.common.businessentities.storage.ManagedBlockStorage;
import org.ovirt.engine.core.common.businessentities.storage.ManagedBlockStorageDisk;
import org.ovirt.engine.core.common.businessentities.storage.TransferType;
import org.ovirt.engine.core.common.businessentities.storage.VolumeFormat;
import org.ovirt.engine.core.common.errors.EngineError;
import org.ovirt.engine.core.common.errors.EngineException;
import org.ovirt.engine.core.common.errors.EngineMessage;
import org.ovirt.engine.core.common.utils.SizeConverter;
import org.ovirt.engine.core.common.utils.managedblock.ManagedBlockCommandParameters;
import org.ovirt.engine.core.common.utils.managedblock.ManagedBlockExecutor;
import org.ovirt.engine.core.common.utils.managedblock.ManagedBlockExecutor.ManagedBlockCommand;
import org.ovirt.engine.core.common.utils.managedblock.ManagedBlockReturnValue;
import org.ovirt.engine.core.common.vdscommands.AttachManagedBlockStorageVolumeVDSCommandParameters;
import org.ovirt.engine.core.common.vdscommands.ConvertManagedBlockVolumeVDSCommandParameters;
import org.ovirt.engine.core.common.vdscommands.VDSCommandType;
import org.ovirt.engine.core.common.vdscommands.VDSReturnValue;
import org.ovirt.engine.core.compat.CommandStatus;
import org.ovirt.engine.core.compat.Guid;
import org.ovirt.engine.core.dao.DiskImageDynamicDao;
import org.ovirt.engine.core.dao.ImageStorageDomainMapDao;
import org.ovirt.engine.core.dao.ManagedBlockStorageDao;
import org.ovirt.engine.core.utils.JsonHelper;
import org.ovirt.engine.core.utils.transaction.TransactionSupport;

@NonTransactiveCommandAttribute
public class MbsTransferDiskImageCommand<T extends TransferDiskImageParameters>
        extends TransferDiskImageCommand<T> {

    // The callback polls every 1-10 seconds, so this gives the storage about a minute to recover.
    private static final int MAX_CONVERSION_CLEANUP_ATTEMPTS = 10;

    @Inject
    private ManagedBlockStorageDao managedBlockStorageDao;
    @Inject
    private ManagedBlockExecutor managedBlockExecutor;
    @Inject
    private ImageStorageDomainMapDao imageStorageDomainMapDao;
    @Inject
    private DiskImageDynamicDao diskImageDynamicDao;

    public MbsTransferDiskImageCommand(T parameters, CommandContext cmdContext) {
        super(parameters, cmdContext);
    }

    @Override
    protected boolean hostSelectionIgnoresDomainCache() {
        return true;
    }

    @Override
    protected boolean validateImageTransfer() {
        DiskImage diskImage = getDiskImage();
        if (!validate(ManagedBlockStorageDomainValidator.isOperationSupportedByManagedBlockStorage(getActionType()))) {
            return false;
        }
        DiskValidator diskValidator = getDiskValidator(diskImage);
        DiskImagesValidator diskImagesValidator = getDiskImagesValidator(diskImage);
        StorageDomainValidator storageDomainValidator = getStorageDomainValidator(
                storageDomainDao.getForStoragePool(diskImage.getStorageIds().get(0), diskImage.getStoragePoolId()));
        boolean isValid =
                validate(diskValidator.isDiskExists())
                && validate(diskImagesValidator.diskImagesNotIllegal())
                && validate(storageDomainValidator.isDomainExistAndActive());

        if (isBackup()) {
            if (isHybridBackup()) {
                if (!snapshotDao.exists(getBackup().getVmId(), getBackup().getSnapshotId())) {
                    return failValidation(EngineMessage.ACTION_TYPE_FAILED_VM_SNAPSHOT_DOES_NOT_EXIST);
                }
            }
            return isValid && validate(isVmBackupReady()) && validate(isFormatApplicableForBackup());
        }
        return isValid
                && validateActiveDiskPluggedToAnyNonDownVm(diskImage, diskValidator)
                && validate(diskImagesValidator.diskImagesNotLocked());
    }

    @Override
    protected String prepareImage(Guid vdsId) {
        if (isLiveBackup()) {
            return super.prepareImage(vdsId);
        }
        validateHostConnectorForMbs();
        DiskImage disk = getDiskImage();
        if (disk instanceof ManagedBlockStorageDisk) {
            String path = connectAttachAndGetMbsVolumePath((ManagedBlockStorageDisk) disk);
            if (path != null) {
                return path;
            }
        }
        return null;
    }

    @Override
    protected void tearDownImage(Guid vdsId, Guid backupId) {
        if (backupId != null) {
            return;
        }

        DiskImage image = getDiskImage();
        if (image.isDiskSnapshot() && !isDiskSnapshotPluggedToDownVmsOnly(image)) {
            return;
        }

        ImageTransfer entity = imageTransferDao.get(getCommandId());
        if (entity != null && entity.getDiskId() != null) {
            detachManagedBlockVolumeFromHost(entity);
            disconnectManagedBlockVolumeForTransfer(entity);
        }
    }

    @Override
    protected boolean needsConversionAfterUpload() {
        if (getParameters().getTransferType() != TransferType.Upload) {
            return false;
        }
        VolumeFormat srcFmt = getParameters().getSourceVolumeFormat();
        VolumeFormat dstFmt = getParameters().getVolumeFormat();
        if (srcFmt != null) {
            return dstFmt != null && srcFmt != dstFmt;
        }
        // REST/SDK uploads do not set a source format: a qcow2 upload still has to end up as RAW.
        return dstFmt == VolumeFormat.COW;
    }

    @Override
    protected boolean startUploadConversion(StateContext context) {
        return startMbsUploadConversion(context.entity.getVdsId());
    }

    @Override
    protected boolean handleConvertingPhase(StateContext context) {
        Guid dstVolId = getParameters().getConvertedVolumeId();
        if (dstVolId == null) {
            return false;
        }

        if (dstVolId.equals(getDiskImage().getImageId())) {
            // The image swap was already committed (on an earlier pass whose cleanup has to be
            // retried, or before an engine restart), only the cleanup and the completion are left.
            completeMbsConversion(context);
            return true;
        }

        if (getParameters().isConversionFailed()) {
            // An earlier pass failed the conversion but could not remove the converted volume yet.
            failMbsConversion(context);
            return true;
        }

        Guid srcVolId = getParameters().getUploadVolumeId();
        VDS vds = vdsDao.get(context.entity.getVdsId());
        if (vds == null) {
            log.error("Host not found for MBS conversion of transfer '{}'", getCommandId());
            failMbsConversion(context);
            return true;
        }

        VolumeFormat srcFmt = getParameters().getSourceVolumeFormat() != null
                ? getParameters().getSourceVolumeFormat()
                : getParameters().getVolumeFormat();
        String srcFormat = srcFmt == VolumeFormat.COW ? "qcow2" : "raw";
        try {
            ConvertManagedBlockVolumeVDSCommandParameters convertParams =
                    new ConvertManagedBlockVolumeVDSCommandParameters(vds, getStorageDomainId(), srcVolId, dstVolId,
                            srcFormat, "raw");
            VDSReturnValue vdsReturnValue = runVdsCommand(VDSCommandType.ConvertManagedBlockVolume, convertParams);
            if (!vdsReturnValue.getSucceeded()) {
                log.error("ConvertManagedBlockVolume failed for transfer '{}': {}", getCommandId(), vdsReturnValue.getVdsError());
                failMbsConversion(context);
                return true;
            }
            log.info("MBS upload conversion completed for transfer '{}', replacing volume {} with {}",
                    getCommandId(), srcVolId, dstVolId);
            replaceUploadVolume(srcVolId, dstVolId);
        } catch (Exception e) {
            log.error("Failed MBS conversion for transfer '{}': {}", getCommandId(), e);
            failMbsConversion(context);
            return true;
        }
        completeMbsConversion(context);
        return true;
    }

    @Override
    protected boolean setVolumeLegalityInStorage(boolean legal) {
        return true;
    }

    @Override
    protected boolean verifyImage(Guid transferingVdsId) {
        return true;
    }

    private enum MbsConversionStartProgress {
        VOLUME_CREATED,
        CONNECTED_ON_HOST,
        ATTACHED_ON_HOST
    }

    boolean startMbsUploadConversion(Guid vdsId) {
        Guid sdId = getStorageDomainId();
        Guid dstVolId = Guid.newGuid();
        ManagedBlockStorage managedBlockStorage = managedBlockStorageDao.get(sdId);
        if (managedBlockStorage == null) {
            log.error("Managed block storage domain '{}' not found for conversion", sdId);
            return false;
        }

        log.debug("MBS upload conversion for transfer '{}': disk={} srcVol={} -> dstVol={}, srcFmt={} destFmt={}",
                getCommandId(), getParameters().getImageGroupID(), getDiskImage().getImageId(), dstVolId,
                getParameters().getSourceVolumeFormat(), getParameters().getVolumeFormat());

        if (!mbsConversionCreateVolume(managedBlockStorage, dstVolId)) {
            return false;
        }

        VDS vds = vdsDao.get(vdsId);
        if (vds == null || vds.getConnectorInfo() == null) {
            log.error("Host or connector info missing for MBS conversion");
            cleanupOrphanMbsConversionVolume(managedBlockStorage, sdId, vds, dstVolId, null,
                    MbsConversionStartProgress.VOLUME_CREATED);
            return false;
        }

        ActionReturnValue connectResult = mbsConversionConnectVolume(vds, sdId, dstVolId);
        if (!connectResult.getSucceeded()) {
            log.error("Connect failed for MBS conversion: {}", connectResult.getFault());
            cleanupOrphanMbsConversionVolume(managedBlockStorage, sdId, vds, dstVolId, null,
                    MbsConversionStartProgress.VOLUME_CREATED);
            return false;
        }
        Map<String, Object> connectionInfo = connectResult.getActionReturnValue();
        if (connectionInfo == null) {
            log.error("No connection info returned for MBS conversion");
            cleanupOrphanMbsConversionVolume(managedBlockStorage, sdId, vds, dstVolId, null,
                    MbsConversionStartProgress.CONNECTED_ON_HOST);
            return false;
        }

        if (!mbsConversionAttachVolume(vds, connectionInfo, sdId, dstVolId)) {
            log.error("Attach failed for MBS conversion");
            cleanupOrphanMbsConversionVolume(managedBlockStorage, sdId, vds, dstVolId, connectionInfo,
                    MbsConversionStartProgress.CONNECTED_ON_HOST);
            return false;
        }

        try {
            getParameters().setUploadVolumeId(getDiskImage().getImageId());
            getParameters().setConvertedVolumeId(dstVolId);
            persistCommand(getParameters().getParentCommand(), true);
            log.info("Started MBS upload conversion for transfer '{}': convertedVolumeId={}",
                    getCommandId(), dstVolId);
            return true;
        } catch (Exception e) {
            log.error("Failed to persist MBS upload conversion for transfer '{}': {}", getCommandId(), e);
            cleanupOrphanMbsConversionVolume(managedBlockStorage, sdId, vds, dstVolId, connectionInfo,
                    MbsConversionStartProgress.ATTACHED_ON_HOST);
            return false;
        }
    }

    private boolean mbsConversionCreateVolume(ManagedBlockStorage managedBlockStorage, Guid dstVolId) {
        try {
            long sizeGiB = SizeConverter.convert(getDiskImage().getSize(),
                    SizeConverter.SizeUnit.BYTES, SizeConverter.SizeUnit.GiB).longValue();
            List<String> extraParams = new ArrayList<>();
            extraParams.add(dstVolId.toString());
            extraParams.add(Long.toString(sizeGiB));
            ManagedBlockCommandParameters params = new ManagedBlockCommandParameters(
                    JsonHelper.mapToJson(managedBlockStorage.getAllDriverOptions(), false),
                    extraParams, getCorrelationId());
            if (!managedBlockExecutor.runCommand(ManagedBlockCommand.CREATE_VOLUME, params).getSucceed()) {
                log.error("CREATE_VOLUME failed for transfer '{}'", getCommandId());
                return false;
            }
            return true;
        } catch (Exception e) {
            log.error("CREATE_VOLUME raised for transfer '{}': {}", getCommandId(), e);
            return false;
        }
    }

    private ActionReturnValue mbsConversionConnectVolume(VDS vds, Guid sdId, Guid dstVolId) {
        ConnectManagedBlockStorageDeviceCommandParameters connectParams =
                new ConnectManagedBlockStorageDeviceCommandParameters(sdId, vds.getConnectorInfo(), dstVolId);
        return runInternalAction(ActionType.ConnectManagedBlockStorageDevice, connectParams);
    }

    private boolean mbsConversionAttachVolume(VDS vds, Map<String, Object> connectionInfo, Guid sdId,
            Guid dstVolId) {
        AttachManagedBlockStorageVolumeVDSCommandParameters attachParams =
                new AttachManagedBlockStorageVolumeVDSCommandParameters(vds, connectionInfo, sdId);
        attachParams.setVolumeId(dstVolId);
        try {
            VDSReturnValue attachResult = runVdsCommand(VDSCommandType.AttachManagedBlockStorageVolume, attachParams);
            if (!attachResult.getSucceeded()) {
                log.error("Attach failed for MBS conversion: {}", attachResult.getVdsError());
                return false;
            }
            return true;
        } catch (Exception e) {
            log.error("Attach raised for MBS conversion: {}", e);
            return false;
        }
    }

    private void cleanupOrphanMbsConversionVolume(ManagedBlockStorage mbs, Guid sdId, VDS vds,
            Guid volId, Map<String, Object> connectionInfo, MbsConversionStartProgress progress) {
        if (mbs == null) {
            return;
        }
        log.warn("Cleaning up orphan MBS conversion volume '{}' for transfer '{}' (progress={})",
                volId, getCommandId(), progress);
        if (progress == MbsConversionStartProgress.ATTACHED_ON_HOST && vds != null) {
            mbsTryDetach(vds, sdId, volId);
        }
        if (progress == MbsConversionStartProgress.CONNECTED_ON_HOST
                || progress == MbsConversionStartProgress.ATTACHED_ON_HOST) {
            if (vds != null && connectionInfo != null) {
                mbsConversionTryDisconnectDevice(sdId, vds, volId, connectionInfo);
            }
            mbsTryDisconnect(mbs, volId);
        }
        mbsTryDelete(mbs, volId);
    }

    private void mbsConversionTryDisconnectDevice(Guid sdId, VDS vds, Guid volId,
            Map<String, Object> connectionInfo) {
        try {
            DisconnectManagedBlockStorageDeviceParameters disconnectParams =
                    new DisconnectManagedBlockStorageDeviceParameters(sdId, connectionInfo, volId, vds.getId());
            runInternalAction(ActionType.DisconnectManagedBlockStorageDevice, disconnectParams);
        } catch (Exception e) {
            log.warn("Orphan cleanup: disconnect device for volume {} failed: {}", volId, e);
        }
    }

    /**
     * Points the disk at the converted volume, keeping base_disks.disk_id stable.
     *
     * DB invariant before: images.image_group_id = diskId, images.image_guid = srcVolId
     * DB invariant after:  images.image_group_id = diskId, images.image_guid = dstVolId
     *
     * Only the DB is changed here; the uploaded volume is removed from storage after this
     * commits, so a failure at any point leaves the disk pointing at an existing volume.
     */
    private void replaceUploadVolume(Guid srcVolId, Guid dstVolId) {
        DiskImage currentImage = getDiskImage();
        DiskImage convertedImage = DiskImage.copyOf(currentImage);
        convertedImage.setImageId(dstVolId);
        convertedImage.setVolumeFormat(VolumeFormat.RAW);
        convertedImage.setActive(true);
        convertedImage.setParentId(Guid.Empty);
        convertedImage.setImageTemplateId(Guid.Empty);

        TransactionSupport.executeInNewTransaction(() -> {
            imageStorageDomainMapDao.remove(srcVolId);
            diskImageDynamicDao.remove(srcVolId);
            imageDao.remove(srcVolId);

            imagesHandler.saveImage(convertedImage);
            DiskImageDynamic dynamic = new DiskImageDynamic();
            dynamic.setId(dstVolId);
            dynamic.setActualSize(convertedImage.getSize());
            diskImageDynamicDao.save(dynamic);
            return null;
        });

        setImageId(dstVolId);
    }

    /**
     * Runs after the DB points at the converted volume: releases both volumes on the host and
     * deletes the uploaded one. A failed step keeps the transfer in CONVERTING so that it is
     * retried on the next poll. Once the retries are exhausted the transfer still succeeds, as
     * the disk is not affected, and the uploaded volume is reported for manual removal.
     */
    private void completeMbsConversion(StateContext context) {
        Guid sdId = getStorageDomainId();
        ManagedBlockStorage mbs = managedBlockStorageDao.get(sdId);
        VDS vds = vdsDao.get(context.entity.getVdsId());
        Guid srcVolId = getParameters().getUploadVolumeId();

        boolean cleanedUp = releaseVolume(vds, mbs, sdId, getParameters().getConvertedVolumeId());
        if (!getParameters().isUploadVolumeRemoved()) {
            if (removeVolume(vds, mbs, sdId, srcVolId)) {
                getParameters().setUploadVolumeRemoved(true);
                persistCommand(getParameters().getParentCommand(), true);
            } else {
                cleanedUp = false;
            }
        }

        if (!cleanedUp) {
            if (retryConversionCleanup()) {
                return;
            }
            log.error("Failed to clean up after the conversion of transfer '{}', the uploaded volume '{}' "
                    + "may have to be removed manually from storage domain '{}'", getCommandId(), srcVolId, sdId);
        }

        setImageStatus(ImageStatus.OK);
        setAuditLogTypeFromPhase(ImageTransferPhase.FINISHED_SUCCESS);
        setCommandStatus(CommandStatus.SUCCEEDED);
    }

    /**
     * Fails the conversion before the DB was switched to the converted volume. The converted
     * volume is removed here, retried on the next poll if that fails; the uploaded volume and
     * the disk are cleaned up by the regular transfer failure flow.
     */
    private void failMbsConversion(StateContext context) {
        if (!getParameters().isConversionFailed()) {
            getParameters().setConversionFailed(true);
            persistCommand(getParameters().getParentCommand(), true);
        }

        Guid dstVolId = getParameters().getConvertedVolumeId();
        if (dstVolId != null) {
            Guid sdId = getStorageDomainId();
            ManagedBlockStorage mbs = managedBlockStorageDao.get(sdId);
            VDS vds = vdsDao.get(context.entity.getVdsId());
            if (removeVolume(vds, mbs, sdId, dstVolId)) {
                getParameters().setConvertedVolumeId(null);
                persistCommand(getParameters().getParentCommand(), true);
            } else if (retryConversionCleanup()) {
                return;
            } else {
                log.error("Failed to delete converted volume '{}' of failed transfer '{}', "
                        + "it has to be removed manually from storage domain '{}'", dstVolId, getCommandId(), sdId);
            }
        }
        updateEntityPhase(ImageTransferPhase.FINALIZING_FAILURE);
    }

    /**
     * Counts a failed cleanup attempt.
     *
     * @return true if the transfer should stay in CONVERTING and retry the cleanup on the next poll
     */
    private boolean retryConversionCleanup() {
        int attempts = getParameters().getConversionCleanupAttempts() + 1;
        getParameters().setConversionCleanupAttempts(attempts);
        persistCommand(getParameters().getParentCommand(), true);
        if (attempts < MAX_CONVERSION_CLEANUP_ATTEMPTS) {
            log.warn("Cleanup after the conversion of transfer '{}' failed, retrying (attempt {}/{})",
                    getCommandId(), attempts, MAX_CONVERSION_CLEANUP_ATTEMPTS);
            return true;
        }
        return false;
    }

    /**
     * Detaches the volume from the host and disconnects it, both steps are idempotent.
     */
    private boolean releaseVolume(VDS vds, ManagedBlockStorage mbs, Guid sdId, Guid volId) {
        if (vds != null && !mbsTryDetach(vds, sdId, volId)) {
            return false;
        }
        return mbsTryDisconnect(mbs, volId);
    }

    private boolean removeVolume(VDS vds, ManagedBlockStorage mbs, Guid sdId, Guid volId) {
        if (volId == null) {
            return true;
        }
        return releaseVolume(vds, mbs, sdId, volId) && mbsTryDelete(mbs, volId);
    }

    private ManagedBlockCommandParameters buildMbsParams(ManagedBlockStorage mbs, Guid volId)
            throws IOException {
        return new ManagedBlockCommandParameters(
                JsonHelper.mapToJson(mbs.getAllDriverOptions(), false),
                Collections.singletonList(volId.toString()),
                getCorrelationId());
    }

    private boolean mbsTryDetach(VDS vds, Guid sdId, Guid volId) {
        try {
            AttachManagedBlockStorageVolumeVDSCommandParameters params =
                    new AttachManagedBlockStorageVolumeVDSCommandParameters(vds);
            params.setVolumeId(volId);
            params.setStorageDomainId(sdId);
            VDSReturnValue returnValue = runVdsCommand(VDSCommandType.DetachManagedBlockStorageVolume, params);
            if (!returnValue.getSucceeded()) {
                log.warn("Detach volume '{}' failed: {}", volId, returnValue.getVdsError());
                return false;
            }
            return true;
        } catch (Exception e) {
            log.warn("Detach volume '{}' failed: {}", volId, e);
            return false;
        }
    }

    private boolean mbsTryDisconnect(ManagedBlockStorage mbs, Guid volId) {
        return mbsTryRun(mbs, ManagedBlockCommand.DISCONNECT_VOLUME, volId);
    }

    private boolean mbsTryDelete(ManagedBlockStorage mbs, Guid volId) {
        return mbsTryRun(mbs, ManagedBlockCommand.DELETE_VOLUME, volId);
    }

    private boolean mbsTryRun(ManagedBlockStorage mbs, ManagedBlockCommand command, Guid volId) {
        if (mbs == null) {
            return false;
        }
        try {
            ManagedBlockReturnValue returnValue = managedBlockExecutor.runCommand(command, buildMbsParams(mbs, volId));
            if (returnValue == null || !returnValue.getSucceed()) {
                log.warn("Managed block {} for '{}' failed", command, volId);
                return false;
            }
            return true;
        } catch (Exception e) {
            log.warn("Managed block {} for '{}' failed: {}", command, volId, e);
            return false;
        }
    }

    private void validateHostConnectorForMbs() {
        if (getVds() == null || getVds().getConnectorInfo() == null) {
            throw new EngineException(EngineError.StorageException,
                    "Host has no connector info; cannot connect managed block volume for image transfer");
        }
    }

    private String connectAttachAndGetMbsVolumePath(ManagedBlockStorageDisk mbsDisk) {
        Guid storageDomainId = mbsDisk.getStorageIds().isEmpty()
                ? getStorageDomainId()
                : mbsDisk.getStorageIds().get(0);
        Map<String, Object> connectionInfo = connectMbsVolume(storageDomainId, mbsDisk.getImageId());
        if (connectionInfo == null) {
            return null;
        }
        return attachMbsVolumeAndGetPath(storageDomainId, mbsDisk.getImageId(), connectionInfo);
    }

    private Map<String, Object> connectMbsVolume(Guid storageDomainId, Guid volumeId) {
        ConnectManagedBlockStorageDeviceCommandParameters connectParams =
                new ConnectManagedBlockStorageDeviceCommandParameters(storageDomainId,
                        getVds().getConnectorInfo(),
                        volumeId);
        ActionReturnValue connectResult =
                runInternalAction(ActionType.ConnectManagedBlockStorageDevice, connectParams);
        if (!connectResult.getSucceeded()) {
            throw new EngineException(EngineError.StorageException,
                    connectResult.getFault() != null ? connectResult.getFault().getMessage() : "Failed to connect managed block volume");
        }
        return connectResult.getActionReturnValue();
    }

    private String attachMbsVolumeAndGetPath(Guid storageDomainId, Guid volumeId, Map<String, Object> connectionInfo) {
        AttachManagedBlockStorageVolumeVDSCommandParameters attachParams =
                new AttachManagedBlockStorageVolumeVDSCommandParameters(getVds(), connectionInfo, storageDomainId);
        attachParams.setVolumeId(volumeId);
        VDSReturnValue attachResult = runVdsCommand(VDSCommandType.AttachManagedBlockStorageVolume, attachParams);
        if (!attachResult.getSucceeded()) {
            throw new EngineException(EngineError.StorageException,
                    attachResult.getVdsError() != null ? attachResult.getVdsError().getMessage() : "Failed to attach managed block volume");
        }
        String path = extractPathFromAttachResult(attachResult.getReturnValue());
        if (path == null) {
            throw new EngineException(EngineError.StorageException,
                    "Attach managed block volume succeeded but did not return a path");
        }
        return FILE_URL_SCHEME + path;
    }

    @SuppressWarnings("unchecked")
    private static String extractPathFromAttachResult(Object returnValue) {
        if (!(returnValue instanceof Map)) {
            return null;
        }
        Map<String, Object> resultMap = (Map<String, Object>) returnValue;
        String path = (String) resultMap.get("path");
        if (path == null) {
            path = (String) resultMap.get("managed_path");
        }
        return path;
    }

    private void detachManagedBlockVolumeFromHost(ImageTransfer imageTransfer) {
        Disk disk = diskDao.get(imageTransfer.getDiskId());
        if (!(disk instanceof ManagedBlockStorageDisk)) {
            return;
        }
        ManagedBlockStorageDisk mbsDisk = (ManagedBlockStorageDisk) disk;
        if (mbsDisk.getStorageIds() == null || mbsDisk.getStorageIds().isEmpty()) {
            return;
        }
        VDS vds = vdsDao.get(imageTransfer.getVdsId());
        if (vds == null) {
            log.warn("Host '{}' not found for managed block volume detach", imageTransfer.getVdsId());
            return;
        }
        mbsTryDetach(vds, mbsDisk.getStorageIds().get(0), mbsDisk.getImageId());
    }

    private void disconnectManagedBlockVolumeForTransfer(ImageTransfer imageTransfer) {
        Disk disk = diskDao.get(imageTransfer.getDiskId());
        if (!(disk instanceof ManagedBlockStorageDisk)) {
            return;
        }
        ManagedBlockStorageDisk mbsDisk = (ManagedBlockStorageDisk) disk;
        if (mbsDisk.getStorageIds() == null || mbsDisk.getStorageIds().isEmpty()) {
            log.warn("Managed block disk '{}' has no storage domain for disconnect", imageTransfer.getDiskId());
            return;
        }
        Guid storageDomainId = mbsDisk.getStorageIds().get(0);
        ManagedBlockStorage managedBlockStorage = managedBlockStorageDao.get(storageDomainId);
        mbsTryDisconnect(managedBlockStorage, mbsDisk.getImageId());
    }
}
