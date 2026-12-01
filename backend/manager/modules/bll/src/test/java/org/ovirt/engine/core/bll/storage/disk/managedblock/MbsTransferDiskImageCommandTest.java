package org.ovirt.engine.core.bll.storage.disk.managedblock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.verification.VerificationMode;
import org.ovirt.engine.core.bll.BaseCommandTest;
import org.ovirt.engine.core.bll.context.CommandContext;
import org.ovirt.engine.core.bll.context.EngineContext;
import org.ovirt.engine.core.bll.interfaces.BackendInternal;
import org.ovirt.engine.core.bll.storage.disk.image.ImageTransferUpdater;
import org.ovirt.engine.core.bll.storage.disk.image.ImagesHandler;
import org.ovirt.engine.core.common.action.ActionReturnValue;
import org.ovirt.engine.core.common.action.ActionType;
import org.ovirt.engine.core.common.action.TransferDiskImageParameters;
import org.ovirt.engine.core.common.businessentities.VDS;
import org.ovirt.engine.core.common.businessentities.storage.DiskContentType;
import org.ovirt.engine.core.common.businessentities.storage.DiskImage;
import org.ovirt.engine.core.common.businessentities.storage.DiskImageDynamic;
import org.ovirt.engine.core.common.businessentities.storage.ImageTransfer;
import org.ovirt.engine.core.common.businessentities.storage.ImageTransferPhase;
import org.ovirt.engine.core.common.businessentities.storage.ManagedBlockStorage;
import org.ovirt.engine.core.common.businessentities.storage.ManagedBlockStorageDisk;
import org.ovirt.engine.core.common.businessentities.storage.PropagateErrors;
import org.ovirt.engine.core.common.businessentities.storage.TransferType;
import org.ovirt.engine.core.common.businessentities.storage.VolumeFormat;
import org.ovirt.engine.core.common.config.ConfigValues;
import org.ovirt.engine.core.common.interfaces.VDSBrokerFrontend;
import org.ovirt.engine.core.common.utils.SizeConverter;
import org.ovirt.engine.core.common.utils.managedblock.ManagedBlockCommandParameters;
import org.ovirt.engine.core.common.utils.managedblock.ManagedBlockExecutor;
import org.ovirt.engine.core.common.utils.managedblock.ManagedBlockExecutor.ManagedBlockCommand;
import org.ovirt.engine.core.common.utils.managedblock.ManagedBlockReturnValue;
import org.ovirt.engine.core.common.vdscommands.AttachManagedBlockStorageVolumeVDSCommandParameters;
import org.ovirt.engine.core.common.vdscommands.VDSCommandType;
import org.ovirt.engine.core.common.vdscommands.VDSReturnValue;
import org.ovirt.engine.core.compat.CommandStatus;
import org.ovirt.engine.core.compat.Guid;
import org.ovirt.engine.core.dao.DiskDao;
import org.ovirt.engine.core.dao.DiskImageDao;
import org.ovirt.engine.core.dao.DiskImageDynamicDao;
import org.ovirt.engine.core.dao.ImageDao;
import org.ovirt.engine.core.dao.ImageStorageDomainMapDao;
import org.ovirt.engine.core.dao.ManagedBlockStorageDao;
import org.ovirt.engine.core.dao.VdsDao;
import org.ovirt.engine.core.utils.MockConfigDescriptor;
import org.ovirt.engine.core.utils.MockConfigExtension;

@ExtendWith(MockConfigExtension.class)
public class MbsTransferDiskImageCommandTest extends BaseCommandTest {

    private static final Guid DISK_ID = Guid.newGuid();
    private static final Guid STORAGE_DOMAIN_ID = Guid.newGuid();
    private static final Guid VDS_ID = Guid.newGuid();
    private static final Guid UPLOAD_VOLUME_ID = Guid.newGuid();
    private static final Guid CONVERTED_VOLUME_ID = Guid.newGuid();

    @Mock
    private ManagedBlockStorageDao managedBlockStorageDao;

    @Mock
    private ManagedBlockExecutor managedBlockExecutor;

    @Mock
    private ImageStorageDomainMapDao imageStorageDomainMapDao;

    @Mock
    private DiskImageDynamicDao diskImageDynamicDao;

    @Mock
    private DiskDao diskDao;

    @Mock
    private DiskImageDao diskImageDao;

    @Mock
    private ImageDao imageDao;

    @Mock
    private VdsDao vdsDao;

    @Mock
    private ImagesHandler imagesHandler;

    @Mock
    private ImageTransferUpdater imageTransferUpdater;

    @Mock
    private VDSBrokerFrontend vdsBroker;

    @Mock
    private BackendInternal backend;

    @Spy
    @InjectMocks
    private MbsTransferDiskImageCommand<TransferDiskImageParameters> command =
            new MbsTransferDiskImageCommand<>(new TransferDiskImageParameters(),
                    new CommandContext(new EngineContext()));

    // The image the disk currently points at, replaced when the command saves the converted image
    private DiskImage currentImage;

    private final List<ManagedBlockCommand> failingCommands = new ArrayList<>();

    public static Stream<MockConfigDescriptor<?>> mockConfiguration() {
        return Stream.of(MockConfigDescriptor.of(ConfigValues.PropagateDiskErrors, Boolean.FALSE));
    }

    @BeforeEach
    public void setUp() throws Exception {
        TransferDiskImageParameters parameters = command.getParameters();
        parameters.setTransferType(TransferType.Upload);
        parameters.setImageGroupID(DISK_ID);
        parameters.setStorageDomainId(STORAGE_DOMAIN_ID);
        parameters.setSourceVolumeFormat(VolumeFormat.COW);
        parameters.setVolumeFormat(VolumeFormat.RAW);
        parameters.setUploadVolumeId(UPLOAD_VOLUME_ID);
        parameters.setConvertedVolumeId(CONVERTED_VOLUME_ID);

        currentImage = createImage(UPLOAD_VOLUME_ID);
        when(diskDao.get(DISK_ID)).thenAnswer(invocation -> currentImage);
        when(imagesHandler.saveImage(any())).thenAnswer(invocation -> {
            currentImage = invocation.getArgument(0);
            return null;
        });

        VDS vds = new VDS();
        vds.setId(VDS_ID);
        vds.setConnectorInfo(Collections.singletonMap("host", "host"));
        when(vdsDao.get(VDS_ID)).thenReturn(vds);
        when(managedBlockStorageDao.get(STORAGE_DOMAIN_ID))
                .thenReturn(new ManagedBlockStorage(STORAGE_DOMAIN_ID, new HashMap<>(), null));

        when(managedBlockExecutor.runCommand(any(), any())).thenAnswer(invocation ->
                new ManagedBlockReturnValue(failingCommands.contains(invocation.getArgument(0)) ? 1 : 0, ""));
        mockVdsCommand(VDSCommandType.ConvertManagedBlockVolume, true);
        mockVdsCommand(VDSCommandType.DetachManagedBlockStorageVolume, true);

        doNothing().when(command).persistCommand(any(), anyBoolean());
        doNothing().when(command).setCommandStatus(any());
    }

    public static Stream<Arguments> conversionCases() {
        return Stream.of(
                // Browser upload: source format is the file format, destination is always RAW
                Arguments.of(TransferType.Upload, VolumeFormat.COW, VolumeFormat.RAW, true),
                Arguments.of(TransferType.Upload, VolumeFormat.RAW, VolumeFormat.RAW, false),
                // REST/SDK upload: no source format, the requested format is the file format
                Arguments.of(TransferType.Upload, null, VolumeFormat.COW, true),
                Arguments.of(TransferType.Upload, null, VolumeFormat.RAW, false),
                Arguments.of(TransferType.Download, null, VolumeFormat.COW, false));
    }

    @ParameterizedTest
    @MethodSource("conversionCases")
    public void testNeedsConversionAfterUpload(TransferType transferType, VolumeFormat sourceFormat,
            VolumeFormat volumeFormat, boolean expected) {
        command.getParameters().setTransferType(transferType);
        command.getParameters().setSourceVolumeFormat(sourceFormat);
        command.getParameters().setVolumeFormat(volumeFormat);

        assertEquals(expected, command.needsConversionAfterUpload());
    }

    @Test
    public void testConversionSwitchesDiskBeforeDeletingUploadedVolume() throws Exception {
        runConvertingPhase();

        InOrder inOrder = inOrder(vdsBroker, imagesHandler, managedBlockExecutor);
        inOrder.verify(vdsBroker).runVdsCommand(eq(VDSCommandType.ConvertManagedBlockVolume), any());
        inOrder.verify(imagesHandler).saveImage(any());
        inOrder.verify(managedBlockExecutor).runCommand(eq(ManagedBlockCommand.DELETE_VOLUME),
                argThat(p -> p.getExtraParams().contains(UPLOAD_VOLUME_ID.toString())));

        assertEquals(CONVERTED_VOLUME_ID, currentImage.getImageId());
        assertEquals(VolumeFormat.RAW, currentImage.getVolumeFormat());
        verifyDetached(CONVERTED_VOLUME_ID, times(1));
        verifyDetached(UPLOAD_VOLUME_ID, times(1));
        verifyManagedBlock(ManagedBlockCommand.DELETE_VOLUME, CONVERTED_VOLUME_ID, never());
        assertTrue(command.getParameters().isUploadVolumeRemoved());
        verify(command).setCommandStatus(CommandStatus.SUCCEEDED);
    }

    @Test
    public void testConversionKeepsDiskMetadata() throws Exception {
        Guid quotaId = Guid.newGuid();
        currentImage.setDiskAlias("alias");
        currentImage.setDiskDescription("description");
        currentImage.setShareable(true);
        currentImage.setContentType(DiskContentType.DATA);
        currentImage.setPropagateErrors(PropagateErrors.On);
        currentImage.setQuotaId(quotaId);
        currentImage.setSize(SizeConverter.BYTES_IN_GB);

        runConvertingPhase();

        assertEquals(CONVERTED_VOLUME_ID, currentImage.getImageId());
        assertEquals(DISK_ID, currentImage.getId());
        assertEquals("alias", currentImage.getDiskAlias());
        assertEquals("description", currentImage.getDiskDescription());
        assertTrue(currentImage.isShareable());
        assertEquals(DiskContentType.DATA, currentImage.getContentType());
        assertEquals(PropagateErrors.On, currentImage.getPropagateErrors());
        assertEquals(quotaId, currentImage.getQuotaId());
        assertEquals(Collections.singletonList(STORAGE_DOMAIN_ID), currentImage.getStorageIds());

        // The converted volume is RAW, so its actual size is the virtual size
        ArgumentCaptor<DiskImageDynamic> dynamic = ArgumentCaptor.forClass(DiskImageDynamic.class);
        verify(diskImageDynamicDao).save(dynamic.capture());
        assertEquals(CONVERTED_VOLUME_ID, dynamic.getValue().getId());
        assertEquals(SizeConverter.BYTES_IN_GB, dynamic.getValue().getActualSize());
    }

    @Test
    public void testFailedDiskSwitchKeepsUploadedVolume() throws Exception {
        doThrow(new RuntimeException("DB failure")).when(imagesHandler).saveImage(any());

        runConvertingPhase();

        assertEquals(UPLOAD_VOLUME_ID, currentImage.getImageId());
        verifyManagedBlock(ManagedBlockCommand.DELETE_VOLUME, UPLOAD_VOLUME_ID, never());
        verifyManagedBlock(ManagedBlockCommand.DELETE_VOLUME, CONVERTED_VOLUME_ID, times(1));
        assertNull(command.getParameters().getConvertedVolumeId());
        assertEquals(Collections.singletonList(ImageTransferPhase.FINALIZING_FAILURE), updatedPhases());
        verify(command, never()).setCommandStatus(CommandStatus.SUCCEEDED);
    }

    @Test
    public void testCommittedSwitchIsNotConvertedAgain() throws Exception {
        // The engine restarted after the disk was switched to the converted volume
        currentImage = createImage(CONVERTED_VOLUME_ID);

        runConvertingPhase();

        verify(vdsBroker, never()).runVdsCommand(eq(VDSCommandType.ConvertManagedBlockVolume), any());
        verify(imagesHandler, never()).saveImage(any());
        verifyManagedBlock(ManagedBlockCommand.DELETE_VOLUME, UPLOAD_VOLUME_ID, times(1));
        verifyManagedBlock(ManagedBlockCommand.DELETE_VOLUME, CONVERTED_VOLUME_ID, never());
        verify(command).setCommandStatus(CommandStatus.SUCCEEDED);
    }

    @Test
    public void testConversionFailureRemovesConvertedVolume() throws Exception {
        mockVdsCommand(VDSCommandType.ConvertManagedBlockVolume, false);

        runConvertingPhase();

        verifyDetached(CONVERTED_VOLUME_ID, times(1));
        verifyManagedBlock(ManagedBlockCommand.DISCONNECT_VOLUME, CONVERTED_VOLUME_ID, times(1));
        verifyManagedBlock(ManagedBlockCommand.DELETE_VOLUME, CONVERTED_VOLUME_ID, times(1));
        // The uploaded volume belongs to the disk, the regular failure flow removes it
        verifyManagedBlock(ManagedBlockCommand.DELETE_VOLUME, UPLOAD_VOLUME_ID, never());
        verify(imagesHandler, never()).saveImage(any());
        assertNull(command.getParameters().getConvertedVolumeId());
        assertEquals(Collections.singletonList(ImageTransferPhase.FINALIZING_FAILURE), updatedPhases());
    }

    @Test
    public void testFailedCleanupAfterConversionIsRetried() throws Exception {
        failingCommands.add(ManagedBlockCommand.DELETE_VOLUME);

        runConvertingPhase();

        // The transfer stays in CONVERTING and does not finish yet
        assertEquals(1, command.getParameters().getConversionCleanupAttempts());
        assertFalse(command.getParameters().isUploadVolumeRemoved());
        assertTrue(updatedPhases().isEmpty());
        verify(command, never()).setCommandStatus(any());

        failingCommands.clear();
        runConvertingPhase();

        // The conversion ran once, the second pass only retried the cleanup
        verify(vdsBroker, times(1)).runVdsCommand(eq(VDSCommandType.ConvertManagedBlockVolume), any());
        verifyManagedBlock(ManagedBlockCommand.DELETE_VOLUME, UPLOAD_VOLUME_ID, times(2));
        assertTrue(command.getParameters().isUploadVolumeRemoved());
        verify(command).setCommandStatus(CommandStatus.SUCCEEDED);
    }

    @Test
    public void testCleanupAfterConversionGivesUpAfterMaxAttempts() throws Exception {
        currentImage = createImage(CONVERTED_VOLUME_ID);
        command.getParameters().setConversionCleanupAttempts(9);
        failingCommands.add(ManagedBlockCommand.DELETE_VOLUME);

        runConvertingPhase();

        // The disk is fine, only the uploaded volume is left behind
        assertEquals(10, command.getParameters().getConversionCleanupAttempts());
        verify(command).setCommandStatus(CommandStatus.SUCCEEDED);
    }

    @Test
    public void testFailedRemovalOfConvertedVolumeIsRetried() throws Exception {
        mockVdsCommand(VDSCommandType.ConvertManagedBlockVolume, false);
        failingCommands.add(ManagedBlockCommand.DELETE_VOLUME);

        runConvertingPhase();

        assertTrue(command.getParameters().isConversionFailed());
        assertEquals(CONVERTED_VOLUME_ID, command.getParameters().getConvertedVolumeId());
        assertTrue(updatedPhases().isEmpty());

        failingCommands.clear();
        runConvertingPhase();

        // The failed conversion is not run again, only the converted volume removal is retried
        verify(vdsBroker, times(1)).runVdsCommand(eq(VDSCommandType.ConvertManagedBlockVolume), any());
        verifyManagedBlock(ManagedBlockCommand.DELETE_VOLUME, CONVERTED_VOLUME_ID, times(2));
        assertNull(command.getParameters().getConvertedVolumeId());
        assertEquals(Collections.singletonList(ImageTransferPhase.FINALIZING_FAILURE), updatedPhases());
    }

    @Test
    public void testStartConversion() throws Exception {
        command.getParameters().setUploadVolumeId(null);
        command.getParameters().setConvertedVolumeId(null);
        mockConnect(Collections.singletonMap("driver_volume_type", "rbd"));
        mockVdsCommand(VDSCommandType.AttachManagedBlockStorageVolume, true);

        assertTrue(command.startMbsUploadConversion(VDS_ID));

        Guid convertedVolumeId = createdVolumeId();
        assertEquals(UPLOAD_VOLUME_ID, command.getParameters().getUploadVolumeId());
        assertEquals(convertedVolumeId, command.getParameters().getConvertedVolumeId());
        verifyManagedBlock(ManagedBlockCommand.DELETE_VOLUME, convertedVolumeId, never());
    }

    @Test
    public void testStartConversionWithoutConnectionInfoRemovesConvertedVolume() throws Exception {
        command.getParameters().setConvertedVolumeId(null);
        // The volume is connected, but the connection info did not come back
        mockConnect(null);

        assertFalse(command.startMbsUploadConversion(VDS_ID));

        Guid convertedVolumeId = createdVolumeId();
        verifyManagedBlock(ManagedBlockCommand.DISCONNECT_VOLUME, convertedVolumeId, times(1));
        verifyManagedBlock(ManagedBlockCommand.DELETE_VOLUME, convertedVolumeId, times(1));
        verify(vdsBroker, never()).runVdsCommand(eq(VDSCommandType.AttachManagedBlockStorageVolume), any());
        assertNull(command.getParameters().getConvertedVolumeId());
    }

    @Test
    public void testStartConversionAttachFailureRemovesConvertedVolume() throws Exception {
        command.getParameters().setConvertedVolumeId(null);
        mockConnect(Collections.singletonMap("driver_volume_type", "rbd"));
        mockVdsCommand(VDSCommandType.AttachManagedBlockStorageVolume, false);

        assertFalse(command.startMbsUploadConversion(VDS_ID));

        Guid convertedVolumeId = createdVolumeId();
        verify(backend).runInternalAction(eq(ActionType.DisconnectManagedBlockStorageDevice), any(), any());
        verifyManagedBlock(ManagedBlockCommand.DISCONNECT_VOLUME, convertedVolumeId, times(1));
        verifyManagedBlock(ManagedBlockCommand.DELETE_VOLUME, convertedVolumeId, times(1));
        assertNull(command.getParameters().getConvertedVolumeId());
    }

    private void runConvertingPhase() {
        ImageTransfer entity = new ImageTransfer(command.getCommandId());
        entity.setPhase(ImageTransferPhase.CONVERTING);
        entity.setVdsId(VDS_ID);
        entity.setDiskId(DISK_ID);
        command.executeStateHandler(entity, 0, null);
    }

    private static DiskImage createImage(Guid imageId) {
        ManagedBlockStorageDisk image = new ManagedBlockStorageDisk();
        image.setId(DISK_ID);
        image.setImageId(imageId);
        image.setVolumeFormat(VolumeFormat.COW);
        image.setPropagateErrors(PropagateErrors.Off);
        image.setStorageIds(new ArrayList<>(Collections.singletonList(STORAGE_DOMAIN_ID)));
        return image;
    }

    private void mockConnect(Object connectionInfo) {
        ActionReturnValue returnValue = new ActionReturnValue();
        returnValue.setSucceeded(true);
        returnValue.setActionReturnValue(connectionInfo);
        when(backend.runInternalAction(eq(ActionType.ConnectManagedBlockStorageDevice), any(), any()))
                .thenReturn(returnValue);
        when(backend.runInternalAction(eq(ActionType.DisconnectManagedBlockStorageDevice), any(), any()))
                .thenReturn(new ActionReturnValue());
    }

    private Guid createdVolumeId() throws Exception {
        ArgumentCaptor<ManagedBlockCommandParameters> params =
                ArgumentCaptor.forClass(ManagedBlockCommandParameters.class);
        verify(managedBlockExecutor).runCommand(eq(ManagedBlockCommand.CREATE_VOLUME), params.capture());
        return Guid.createGuidFromString(params.getValue().getExtraParams().get(0));
    }

    private void mockVdsCommand(VDSCommandType commandType, boolean succeeded) {
        VDSReturnValue returnValue = new VDSReturnValue();
        returnValue.setSucceeded(succeeded);
        when(vdsBroker.runVdsCommand(eq(commandType), any())).thenReturn(returnValue);
    }

    private void verifyDetached(Guid volumeId, VerificationMode mode) {
        verify(vdsBroker, mode).runVdsCommand(eq(VDSCommandType.DetachManagedBlockStorageVolume),
                argThat(p -> volumeId.equals(((AttachManagedBlockStorageVolumeVDSCommandParameters) p).getVolumeId())));
    }

    private void verifyManagedBlock(ManagedBlockCommand managedBlockCommand, Guid volumeId, VerificationMode mode)
            throws Exception {
        verify(managedBlockExecutor, mode).runCommand(eq(managedBlockCommand),
                argThat(p -> p.getExtraParams().contains(volumeId.toString())));
    }

    private List<ImageTransferPhase> updatedPhases() {
        ArgumentCaptor<ImageTransfer> updates = ArgumentCaptor.forClass(ImageTransfer.class);
        verify(imageTransferUpdater, atLeast(0)).updateEntity(updates.capture(), any(), anyBoolean());
        return updates.getAllValues().stream()
                .map(ImageTransfer::getPhase)
                .filter(phase -> phase != null)
                .collect(Collectors.toList());
    }
}
