package org.ovirt.engine.core.bll.storage.disk.managedblock;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import javax.enterprise.inject.Instance;
import javax.enterprise.inject.Typed;
import javax.inject.Inject;

import org.ovirt.engine.core.bll.ConcurrentChildCommandsExecutionCallback;
import org.ovirt.engine.core.bll.InternalCommandAttribute;
import org.ovirt.engine.core.bll.context.CommandContext;
import org.ovirt.engine.core.bll.storage.disk.managedblock.util.ManagedBlockStorageDiskUtil;
import org.ovirt.engine.core.bll.tasks.interfaces.CommandCallback;
import org.ovirt.engine.core.bll.utils.PermissionSubject;
import org.ovirt.engine.core.common.VdcObjectType;
import org.ovirt.engine.core.common.action.RemoveDiskParameters;
import org.ovirt.engine.core.common.businessentities.SubjectEntity;
import org.ovirt.engine.core.common.businessentities.storage.Disk;
import org.ovirt.engine.core.common.businessentities.storage.DiskImage;
import org.ovirt.engine.core.common.businessentities.storage.ManagedBlockStorage;
import org.ovirt.engine.core.common.utils.Pair;
import org.ovirt.engine.core.common.utils.managedblock.ManagedBlockCommandParameters;
import org.ovirt.engine.core.common.utils.managedblock.ManagedBlockExecutor;
import org.ovirt.engine.core.common.utils.managedblock.ManagedBlockReturnValue;
import org.ovirt.engine.core.compat.Guid;
import org.ovirt.engine.core.dao.BaseDiskDao;
import org.ovirt.engine.core.dao.DiskDao;
import org.ovirt.engine.core.dao.DiskImageDao;
import org.ovirt.engine.core.dao.DiskImageDynamicDao;
import org.ovirt.engine.core.dao.ImageDao;
import org.ovirt.engine.core.dao.ImageStorageDomainMapDao;
import org.ovirt.engine.core.dao.ManagedBlockStorageDao;
import org.ovirt.engine.core.utils.JsonHelper;
import org.ovirt.engine.core.utils.transaction.TransactionSupport;

@InternalCommandAttribute
public class RemoveManagedBlockStorageDiskCommand<T extends RemoveDiskParameters>
        extends ManagedBlockStorageDiskCommandBase<T> {

    @Inject
    private ImageDao imageDao;

    @Inject
    private DiskImageDao diskImageDao;

    @Inject
    private DiskDao diskDao;

    @Inject
    private ImageStorageDomainMapDao imageStorageDomainMapDao;

    @Inject
    private DiskImageDynamicDao diskImageDynamicDao;

    @Inject
    private ManagedBlockExecutor managedBlockExecutor;

    @Inject
    private ManagedBlockStorageDao managedBlockStorageDao;

    @Inject
    private BaseDiskDao baseDiskDao;

    @Inject
    private ManagedBlockStorageDiskUtil managedBlockStorageDiskUtil;

    @Inject
    @Typed(ConcurrentChildCommandsExecutionCallback.class)
    private Instance<ConcurrentChildCommandsExecutionCallback> callbackProvider;

    public RemoveManagedBlockStorageDiskCommand(T parameters, CommandContext cmdContext) {
        super(parameters, cmdContext);
    }

    @Override
    protected boolean validate() {
        return true;
    }

    @Override
    protected void executeCommand() {
        ManagedBlockStorage managedBlockStorage = managedBlockStorageDao.get(getParameters().getStorageDomainId());
        Guid volumeId = getVolumeId();
        List<String> extraParams = new ArrayList<>();
        extraParams.add(volumeId.toString());
        ManagedBlockReturnValue returnValue;

        TransactionSupport.executeInNewTransaction(() -> {
            managedBlockStorageDiskUtil.lockImage(volumeId);
            return null;
        });

        try {
            ManagedBlockCommandParameters params =
                    new ManagedBlockCommandParameters(JsonHelper.mapToJson(managedBlockStorage.getAllDriverOptions(),
                            false),
                            extraParams,
                            getCorrelationId());
            returnValue = managedBlockExecutor.runCommand(ManagedBlockExecutor.ManagedBlockCommand.DELETE_VOLUME, params);
        } catch (Exception e) {
            log.error("Failed to remove volume: {}", e);
            getReturnValue().setActionReturnValue(false);
            return;
        }

        if (!returnValue.getSucceed()) {
            return;
        }

        removeDiskFromDb(volumeId);
        getReturnValue().setActionReturnValue(true);
        refreshAffectedDomain(getParameters().getStorageDomainId());
        setSucceeded(true);
        persistCommandIfNeeded();
    }

    /**
     * The disk id parameter is either a volume id (callers removing a cloned or snapshot volume)
     * or a disk id whose active volume may have a different id (e.g. a disk whose uploaded
     * volume was replaced by a converted one).
     */
    private Guid getVolumeId() {
        Guid diskId = getParameters().getDiskId();
        if (imageDao.get(diskId) != null) {
            return diskId;
        }
        Disk disk = diskDao.get(diskId);
        return disk instanceof DiskImage ? ((DiskImage) disk).getImageId() : diskId;
    }

    private void removeDiskFromDb(Guid volumeId) {
        TransactionSupport.executeInNewTransaction(() -> {
            imageStorageDomainMapDao.remove(volumeId);
            imageDao.remove(volumeId);
            diskImageDynamicDao.remove(volumeId);
            // No-op when the disk id is a cloned or snapshot volume rather than a base disk
            baseDiskDao.remove(getParameters().getDiskId());
            return null;
        });
    }

    @Override
    protected Collection<SubjectEntity> getSubjectEntities() {
        return Collections.singleton(new SubjectEntity(VdcObjectType.Storage, getParameters().getStorageDomainId()));
    }

    @Override
    protected Map<String, Pair<String, String>> getExclusiveLocks() {
        return null;
    }

    @Override
    public List<PermissionSubject> getPermissionCheckSubjects() {
        return null;
    }

    @Override
    public CommandCallback getCallback() {
        return callbackProvider.get();
    }

    @Override
    protected void endSuccessfully() {
        managedBlockStorageDiskUtil.unlockImage(getVolumeId());
        super.endSuccessfully();
    }

    @Override
    protected void endWithFailure() {
        endSuccessfully();
    }
}
