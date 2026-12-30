package org.ovirt.engine.core.bll.snapshots;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import javax.enterprise.inject.Instance;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.ovirt.engine.core.bll.BaseCommandTest;
import org.ovirt.engine.core.bll.ConcurrentChildCommandsExecutionCallback;
import org.ovirt.engine.core.bll.ValidateTestUtils;
import org.ovirt.engine.core.bll.ValidationResult;
import org.ovirt.engine.core.bll.context.CommandContext;
import org.ovirt.engine.core.bll.context.CompensationContext;
import org.ovirt.engine.core.bll.context.EngineContext;
import org.ovirt.engine.core.bll.quota.QuotaManager;
import org.ovirt.engine.core.bll.tasks.CommandCoordinatorUtil;
import org.ovirt.engine.core.bll.validator.VmValidator;
import org.ovirt.engine.core.bll.validator.storage.MultipleStorageDomainsValidator;
import org.ovirt.engine.core.common.action.ActionType;
import org.ovirt.engine.core.common.action.RemoveSnapshotParameters;
import org.ovirt.engine.core.common.action.RemoveSnapshotSingleDiskParameters;
import org.ovirt.engine.core.common.businessentities.Cluster;
import org.ovirt.engine.core.common.businessentities.CommandEntity;
import org.ovirt.engine.core.common.businessentities.Snapshot;
import org.ovirt.engine.core.common.businessentities.Snapshot.SnapshotType;
import org.ovirt.engine.core.common.businessentities.StorageDomain;
import org.ovirt.engine.core.common.businessentities.StoragePool;
import org.ovirt.engine.core.common.businessentities.StoragePoolStatus;
import org.ovirt.engine.core.common.businessentities.VM;
import org.ovirt.engine.core.common.businessentities.VMStatus;
import org.ovirt.engine.core.common.businessentities.VmBackup;
import org.ovirt.engine.core.common.businessentities.VmBackupPhase;
import org.ovirt.engine.core.common.businessentities.VmTemplate;
import org.ovirt.engine.core.common.businessentities.storage.DiskImage;
import org.ovirt.engine.core.common.businessentities.storage.StorageType;
import org.ovirt.engine.core.common.businessentities.storage.VmBackupType;
import org.ovirt.engine.core.common.errors.EngineMessage;
import org.ovirt.engine.core.compat.Guid;
import org.ovirt.engine.core.compat.Version;
import org.ovirt.engine.core.dao.DiskImageDao;
import org.ovirt.engine.core.dao.ImageDao;
import org.ovirt.engine.core.dao.SnapshotDao;
import org.ovirt.engine.core.dao.StoragePoolDao;
import org.ovirt.engine.core.dao.VmBackupDao;
import org.ovirt.engine.core.dao.VmStaticDao;
import org.ovirt.engine.core.dao.VmTemplateDao;
import org.ovirt.engine.core.utils.SerializationFactory;

/** A test case for the {@link RemoveSnapshotCommand} class. */
@MockitoSettings(strictness = Strictness.LENIENT)
public class RemoveSnapshotCommandTest extends BaseCommandTest {

    /** The command to test */
    @Spy
    @InjectMocks
    private RemoveSnapshotCommand<RemoveSnapshotParameters> cmd =
            new RemoveSnapshotCommand<>(new RemoveSnapshotParameters(Guid.newGuid(), Guid.newGuid()),
                    new CommandContext(new EngineContext()));

    @Mock
    private VmTemplateDao vmTemplateDao;

    @Mock
    private DiskImageDao diskImageDao;

    @Mock
    private StoragePoolDao spDao;

    @Mock
    private SnapshotDao snapshotDao;

    @Mock
    private VmBackupDao vmBackupDao;

    @Spy
    private SnapshotsValidator snapshotValidator;

    private MultipleStorageDomainsValidator storageDomainsValidator;

    private static final Guid STORAGE_DOMAIN_ID = Guid.newGuid();
    private static final Guid STORAGE_POOL_ID = Guid.newGuid();

    @Mock
    private ImageDao imageDao;

    @Mock
    private VmStaticDao vmStaticDao;

    @Mock
    private CommandCoordinatorUtil commandCoordinatorUtil;

    @Mock
    private QuotaManager quotaManager;

    @Mock
    private CompensationContext compensationContext;

    @Mock
    private Instance<ConcurrentChildCommandsExecutionCallback> callbackProvider;

    @Test
    void failedMergeUnlocksCompletedSiblingFromParametersSavedBeforeDispatch() throws Exception {
        DiskImage completedSource = new DiskImage();
        completedSource.setId(Guid.newGuid());
        completedSource.setImageId(Guid.newGuid());
        completedSource.setStorageIds(new ArrayList<>(Collections.singletonList(STORAGE_DOMAIN_ID)));
        DiskImage failedSource = new DiskImage();
        failedSource.setId(Guid.newGuid());
        failedSource.setImageId(Guid.newGuid());
        failedSource.setStorageIds(new ArrayList<>(Collections.singletonList(STORAGE_DOMAIN_ID)));
        when(diskImageDao.getAllSnapshotsForVmSnapshot(cmd.getParameters().getSnapshotId()))
                .thenReturn(Arrays.asList(completedSource, failedSource));
        when(callbackProvider.get()).thenReturn(new ConcurrentChildCommandsExecutionCallback());
        cmd.getVm().setStatus(VMStatus.Up);
        cmd.setCompensationContext(compensationContext);
        doReturn(0L).when(cmd).getSessionSeqId();

        // Serialize at the real submission persistence boundary, as CommandEntityDaoImpl does.
        AtomicReference<String> persistedParameters = new AtomicReference<>();
        doAnswer(invocation -> {
            CommandEntity entity = invocation.getArgument(0);
            assertTrue(entity.isCallbackEnabled());
            persistedParameters.set(SerializationFactory.getSerializer().serialize(entity.getCommandParameters()));
            return null;
        }).when(commandCoordinatorUtil).persistCommand(any(), any());

        AtomicReference<String> parametersAtFirstDispatch = new AtomicReference<>();
        doAnswer(invocation -> {
            assertNotNull(persistedParameters.get());
            parametersAtFirstDispatch.compareAndSet(null, persistedParameters.get());
            return null;
        }).when(commandCoordinatorUtil).executeAsyncCommand(eq(ActionType.RemoveSnapshotSingleDiskLive), any(), any());

        cmd.executeCommand();

        verify(commandCoordinatorUtil, times(2)).executeAsyncCommand(
                eq(ActionType.RemoveSnapshotSingleDiskLive),
                argThat(parameters -> ((RemoveSnapshotSingleDiskParameters) parameters).isLeaveLocked()), any());
        RemoveSnapshotParameters restoredParameters = SerializationFactory.getDeserializer()
                .deserialize(parametersAtFirstDispatch.get(), RemoveSnapshotParameters.class);
        assertNotSame(cmd.getParameters(), restoredParameters);
        assertEquals(cmd.getCommandId(), restoredParameters.getCommandId());
        assertEquals(Arrays.asList(completedSource.getId(), failedSource.getId()),
                restoredParameters.getImageGroupIds());
        assertTrue(restoredParameters.isNeedsLocking());
        assertTrue(restoredParameters.isPreserveImageLocks());
        restoredParameters.setTaskGroupSuccess(false);

        // A new command has no cached source images. Only the failed sibling remains in the snapshot.
        RestoredCommandFixture restored = new RestoredCommandFixture(restoredParameters);
        try (AutoCloseable mocks = MockitoAnnotations.openMocks(restored)) {
            VM vm = new VM();
            vm.setId(restoredParameters.getVmId());
            vm.setStatus(VMStatus.Down);
            doReturn(vm).when(restored.cmd).getVm();
            Snapshot snapshot = new Snapshot();
            snapshot.setId(restoredParameters.getSnapshotId());
            when(restored.snapshotDao.get(snapshot.getId())).thenReturn(snapshot);
            when(restored.diskImageDao.getAllSnapshotsForVmSnapshot(restoredParameters.getSnapshotId()))
                    .thenReturn(Collections.singletonList(failedSource));
            assertEquals(Collections.singletonList(failedSource), restored.cmd.getSourceImages());
            restored.cmd.endWithFailure();

            verify(restored.imageDao).unlockImagesByImageGroupId(completedSource.getId());
            verify(restored.imageDao).unlockImagesByImageGroupId(failedSource.getId());
            verifyNoMoreInteractions(restored.imageDao);
        }
    }

    private static class RestoredCommandFixture {
        @Mock
        private DiskImageDao diskImageDao;
        @Mock
        private ImageDao imageDao;
        @Mock
        private SnapshotDao snapshotDao;
        @Mock
        private VmStaticDao vmStaticDao;
        @Spy
        @InjectMocks
        private RemoveSnapshotCommand<RemoveSnapshotParameters> cmd;

        RestoredCommandFixture(RemoveSnapshotParameters parameters) {
            cmd = new RemoveSnapshotCommand<>(parameters, new CommandContext(new EngineContext()));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void parentFinalizationUnlocksSavedGroups(boolean succeeded) {
        Guid completed = Guid.newGuid();
        Guid failed = Guid.newGuid();
        cmd.getParameters().setPreserveImageLocks(true);
        cmd.getParameters().setImageGroupIds(Arrays.asList(completed, failed));
        cmd.getParameters().setTaskGroupSuccess(succeeded);
        if (succeeded) {
            cmd.endSuccessfully();
        } else {
            cmd.endWithFailure();
        }

        verify(imageDao).unlockImagesByImageGroupId(completed);
        verify(imageDao).unlockImagesByImageGroupId(failed);
        verifyNoMoreInteractions(imageDao);
    }

    @Test
    void recoveredLegacyFailureDoesNotUnlockCompletedGroup() {
        DiskImage remaining = new DiskImage();
        remaining.setId(Guid.newGuid());
        Guid completed = Guid.newGuid();
        cmd.getParameters().setImageGroupIds(Arrays.asList(completed, remaining.getId()));
        when(diskImageDao.getAllSnapshotsForVmSnapshot(cmd.getParameters().getSnapshotId()))
                .thenReturn(Collections.singletonList(remaining));

        cmd.endWithFailure();

        verify(imageDao).unlockImagesByImageGroupId(remaining.getId());
        verifyNoMoreInteractions(imageDao);
    }

    @BeforeEach
    public void setUp() {
        mockVm();
        mockStorageDomain();
        VmValidator vmValidator = spy(new VmValidator(cmd.getVm()));
        doReturn(ValidationResult.VALID).when(vmValidator).vmNotHavingDeviceSnapshotsAttachedToOtherVms(anyBoolean());
        doReturn(vmValidator).when(cmd).createVmValidator(any());
        doReturn(STORAGE_POOL_ID).when(cmd).getStoragePoolId();
        mockSnapshot(SnapshotType.REGULAR);
        spySdValidator();
    }

    private void mockStorageDomain() {
        StorageDomain storageDomain = new StorageDomain();
        storageDomain.setStorageType(StorageType.NFS);
        doReturn(storageDomain).when(cmd).getStorageDomain();
        doReturn(storageDomain).when(cmd).getStorageDomain();
    }

    private void mockVm() {
        VM vm = new VM();
        vm.setId(Guid.newGuid());
        vm.setStatus(VMStatus.Down);
        vm.setStoragePoolId(STORAGE_POOL_ID);
        doReturn(vm).when(cmd).getVm();
    }

    private void mockCluster(Version compatabilityVersion) {
        Cluster cluster = new Cluster();
        cluster.setId(Guid.newGuid());
        cluster.setCompatibilityVersion(compatabilityVersion);
        doReturn(cluster).when(cmd).getCluster();
    }

    private void mockSnapshot(SnapshotType snapshotType) {
        Snapshot snapshot = new Snapshot();
        snapshot.setId(cmd.getParameters().getSnapshotId());
        snapshot.setType(snapshotType);
        doReturn(snapshot).when(snapshotDao).get(snapshot.getId());
    }

    private void mockBackup() {
        VmBackup vmBackup = new VmBackup();
        vmBackup.setPhase(VmBackupPhase.READY);
        vmBackup.setBackupType(VmBackupType.Hybrid);
        doReturn(List.of(vmBackup)).when(vmBackupDao).getAllForVm(any());
    }

    private void spySdValidator() {
        Set<Guid> sdIds = new HashSet<>(Collections.singletonList(STORAGE_DOMAIN_ID));
        storageDomainsValidator = spy(new MultipleStorageDomainsValidator(STORAGE_POOL_ID, sdIds));
        doReturn(storageDomainsValidator).when(cmd).getStorageDomainsValidator(any(), any());
        doReturn(sdIds).when(cmd).getStorageDomainsIds();
        doReturn(ValidationResult.VALID).when(storageDomainsValidator).allDomainsExistAndActive();
        doReturn(ValidationResult.VALID).when(storageDomainsValidator).allDomainsWithinThresholds();
        doReturn(ValidationResult.VALID).when(storageDomainsValidator).allDomainsHaveSpaceForMerge(any(), any());
        doReturn(ValidationResult.VALID).when(storageDomainsValidator).isSupportedByManagedBlockStorageDomains(ActionType.Unknown);
    }

    @Test
    public void testValidateImageNotInTemplateTrue() {
        when(vmTemplateDao.get(mockSourceImageAndGetId())).thenReturn(null);
        assertTrue(cmd.validateImageNotInTemplate(), "validation should succeed");
    }

    @Test
    public void testValidateImageNotInTemplateFalse() {
        when(vmTemplateDao.get(mockSourceImageAndGetId())).thenReturn(new VmTemplate());
        assertFalse(cmd.validateImageNotInTemplate(), "validation should succeed");
    }

    @Test
    public void testValidateSnapshotNotActiveTrue() {
        mockSnapshot(SnapshotType.REGULAR);
        assertTrue(cmd.validateSnapshotType(), "validation should succeed");
    }

    @Test
    public void testValidateSnapshotNotActiveFalse() {
        mockSnapshot(SnapshotType.ACTIVE);
        assertFalse(cmd.validateSnapshotType(), "validation should fail");
    }

    @Test
    public void testValidateEnoughSpace() {
        prepareForVmValidatorTests();
        spySdValidator();
        doReturn(ValidationResult.VALID).when(snapshotValidator).vmSnapshotDisksNotDuringMerge(any(), any());
        when(callbackProvider.get()).thenReturn(new ConcurrentChildCommandsExecutionCallback());
        cmd.getVm().setStatus(VMStatus.Up);
        List<DiskImage> parentSnapshots = mockDisksList(2);
        doReturn(parentSnapshots).when(cmd).getSourceImages();

        ValidateTestUtils.runAndAssertValidateSuccess(cmd);
    }

    @Test
    public void testValidateNotEnoughSpace() {
        prepareForVmValidatorTests();
        spySdValidator();
        when(callbackProvider.get()).thenReturn(new ConcurrentChildCommandsExecutionCallback());
        cmd.getVm().setStatus(VMStatus.Up);
        mockDisksList(2);

        doReturn(ValidationResult.VALID).when(snapshotValidator).vmSnapshotDisksNotDuringMerge(any(), any());
        when(storageDomainsValidator.allDomainsHaveSpaceForMerge(any(), any()))
                .thenReturn(new ValidationResult(EngineMessage.ACTION_TYPE_FAILED_DISK_SPACE_LOW_ON_STORAGE_DOMAIN));

        ValidateTestUtils.runAndAssertValidateFailure(cmd, EngineMessage.ACTION_TYPE_FAILED_DISK_SPACE_LOW_ON_STORAGE_DOMAIN);
    }


    private void prepareForVmValidatorTests() {
        StoragePool sp = new StoragePool();
        sp.setId(STORAGE_POOL_ID);
        sp.setStatus(StoragePoolStatus.Up);

        cmd.setSnapshotName("someSnapshot");
        doReturn(ValidationResult.VALID).when(snapshotValidator).vmNotDuringSnapshot(any());
        doReturn(ValidationResult.VALID).when(snapshotValidator).vmNotInPreview(any());
        doReturn(ValidationResult.VALID).when(snapshotValidator).snapshotExists(any(), any());
        doReturn(true).when(cmd).validateImages();
        doReturn(sp).when(spDao).get(STORAGE_POOL_ID);
        doReturn(Collections.emptyList()).when(cmd).getSourceImages();
    }

    @Test
    public void testValidateVmUpHostCapable() {
        prepareForVmValidatorTests();
        doReturn(ValidationResult.VALID).when(snapshotValidator).vmSnapshotDisksNotDuringMerge(any(), any());
        when(callbackProvider.get()).thenReturn(new ConcurrentChildCommandsExecutionCallback());
        cmd.getVm().setStatus(VMStatus.Up);
        ValidateTestUtils.runAndAssertValidateSuccess(cmd);
    }

    @Test
    public void testValidateVmDown() {
        prepareForVmValidatorTests();
        doReturn(ValidationResult.VALID).when(snapshotValidator).vmSnapshotDisksNotDuringMerge(any(), any());
        cmd.getVm().setStatus(VMStatus.Down);
        ValidateTestUtils.runAndAssertValidateSuccess(cmd);
    }

    @Test
    public void testValidateVmMigrating() {
        prepareForVmValidatorTests();
        doReturn(ValidationResult.VALID).when(snapshotValidator).vmSnapshotDisksNotDuringMerge(any(), any());
        cmd.getVm().setStatus(VMStatus.MigratingTo);
        ValidateTestUtils.runAndAssertValidateFailure(cmd,
                EngineMessage.ACTION_TYPE_FAILED_VM_IS_NOT_DOWN_OR_UP);
    }

    @Test
    public void testValidateVmInBackup() {
        mockBackup();
        when(callbackProvider.get()).thenReturn(new ConcurrentChildCommandsExecutionCallback());
        cmd.getVm().setStatus(VMStatus.Up);
        ValidateTestUtils.runAndAssertValidateFailure(cmd,
                EngineMessage.ACTION_TYPE_FAILED_VM_IS_DURING_BACKUP);
    }

    @Test
    public void testValidateVmInBackupFinalizing() {
        prepareForVmValidatorTests();
        doReturn(ValidationResult.VALID).when(snapshotValidator).vmSnapshotDisksNotDuringMerge(any(), any());
        mockBackup();
        when(callbackProvider.get()).thenReturn(new ConcurrentChildCommandsExecutionCallback());
        cmd.getVm().setStatus(VMStatus.Up);
        cmd.getParameters().setParentCommand(ActionType.HybridBackup);
        ValidateTestUtils.runAndAssertValidateSuccess(cmd);
    }

    /** Mocks a call to {@link RemoveSnapshotCommand#getSourceImages()} and returns its image guid */
    private Guid mockSourceImageAndGetId() {
        return mockSourceImage().getImageId();
    }

    private DiskImage createDiskImage(Guid storageDomainId) {
        DiskImage image = new DiskImage();
        image.setImageId(Guid.newGuid());
        ArrayList<Guid> sdIds = new ArrayList<>(Collections.singletonList(storageDomainId));
        image.setStorageIds(sdIds);
        return image;
    }

    /** Mocks a call to {@link RemoveSnapshotCommand#getSourceImages()} and returns the DiskImage */
    private DiskImage mockSourceImage() {
        DiskImage image = createDiskImage(STORAGE_DOMAIN_ID);
        doReturn(Collections.singletonList(image)).when(cmd).getSourceImages();
        when(diskImageDao.get(image.getImageId())).thenReturn(image);

        return image;
    }

    /** Mocks a call to {@link RemoveSnapshotCommand#getSourceImages()} and returns list of images */
    private List<DiskImage> mockDisksList(int numberOfDisks) {
        List<DiskImage> disksList = new ArrayList<>(numberOfDisks);
        for (int index = 0; index < numberOfDisks; index++) {
            DiskImage image = createDiskImage(STORAGE_DOMAIN_ID);
            disksList.add(image);
        }
        doReturn(disksList).when(cmd).getSourceImages();
        return disksList;
    }
}
