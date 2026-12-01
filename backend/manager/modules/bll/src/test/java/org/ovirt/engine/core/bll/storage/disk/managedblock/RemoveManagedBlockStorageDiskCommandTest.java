package org.ovirt.engine.core.bll.storage.disk.managedblock;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.HashMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.ovirt.engine.core.bll.BaseCommandTest;
import org.ovirt.engine.core.bll.storage.disk.managedblock.util.ManagedBlockStorageDiskUtil;
import org.ovirt.engine.core.common.action.RemoveDiskParameters;
import org.ovirt.engine.core.common.businessentities.storage.Image;
import org.ovirt.engine.core.common.businessentities.storage.ManagedBlockStorage;
import org.ovirt.engine.core.common.businessentities.storage.ManagedBlockStorageDisk;
import org.ovirt.engine.core.common.utils.managedblock.ManagedBlockExecutor;
import org.ovirt.engine.core.common.utils.managedblock.ManagedBlockExecutor.ManagedBlockCommand;
import org.ovirt.engine.core.common.utils.managedblock.ManagedBlockReturnValue;
import org.ovirt.engine.core.compat.Guid;
import org.ovirt.engine.core.dao.BaseDiskDao;
import org.ovirt.engine.core.dao.DiskDao;
import org.ovirt.engine.core.dao.DiskImageDynamicDao;
import org.ovirt.engine.core.dao.ImageDao;
import org.ovirt.engine.core.dao.ImageStorageDomainMapDao;
import org.ovirt.engine.core.dao.ManagedBlockStorageDao;

public class RemoveManagedBlockStorageDiskCommandTest extends BaseCommandTest {

    private static final Guid STORAGE_DOMAIN_ID = Guid.newGuid();

    @Mock
    private ImageDao imageDao;

    @Mock
    private DiskDao diskDao;

    @Mock
    private ImageStorageDomainMapDao imageStorageDomainMapDao;

    @Mock
    private DiskImageDynamicDao diskImageDynamicDao;

    @Mock
    private ManagedBlockExecutor managedBlockExecutor;

    @Mock
    private ManagedBlockStorageDao managedBlockStorageDao;

    @Mock
    private BaseDiskDao baseDiskDao;

    @Mock
    private ManagedBlockStorageDiskUtil managedBlockStorageDiskUtil;

    @Spy
    @InjectMocks
    private RemoveManagedBlockStorageDiskCommand<RemoveDiskParameters> command =
            new RemoveManagedBlockStorageDiskCommand<>(new RemoveDiskParameters(), null);

    @BeforeEach
    public void setUp() throws Exception {
        command.getParameters().setStorageDomainId(STORAGE_DOMAIN_ID);
        when(managedBlockStorageDao.get(STORAGE_DOMAIN_ID))
                .thenReturn(new ManagedBlockStorage(STORAGE_DOMAIN_ID, new HashMap<>(), null));
        when(managedBlockExecutor.runCommand(any(), any())).thenReturn(new ManagedBlockReturnValue(0, ""));
        doNothing().when(command).refreshAffectedDomain(any());
        doReturn(null).when(command).getCallback();
    }

    @Test
    public void testRemoveDiskWhoseVolumeIdDiffersFromDiskId() throws Exception {
        // A disk whose uploaded volume was replaced by the converted one
        Guid diskId = Guid.newGuid();
        Guid volumeId = Guid.newGuid();
        mockDisk(diskId, volumeId);
        command.getParameters().setDiskId(diskId);

        command.executeCommand();

        verifyVolumeDeleted(volumeId);
        verifyVolumeRowsRemoved(volumeId);
        verify(baseDiskDao).remove(diskId);
        verify(imageDao, never()).remove(diskId);
    }

    @Test
    public void testRemoveDiskWithSameVolumeId() throws Exception {
        Guid diskId = Guid.newGuid();
        mockDisk(diskId, diskId);
        command.getParameters().setDiskId(diskId);

        command.executeCommand();

        verifyVolumeDeleted(diskId);
        verifyVolumeRowsRemoved(diskId);
        verify(baseDiskDao).remove(diskId);
    }

    @Test
    public void testRemoveVolumeById() throws Exception {
        // Copy and snapshot restore pass the id of a volume, not of a disk
        Guid volumeId = Guid.newGuid();
        when(imageDao.get(volumeId)).thenReturn(new Image());
        command.getParameters().setDiskId(volumeId);

        command.executeCommand();

        verifyVolumeDeleted(volumeId);
        verifyVolumeRowsRemoved(volumeId);
        verify(diskDao, never()).get(any());
    }

    private void mockDisk(Guid diskId, Guid volumeId) {
        ManagedBlockStorageDisk disk = new ManagedBlockStorageDisk();
        disk.setId(diskId);
        disk.setImageId(volumeId);
        disk.setStorageIds(Collections.singletonList(STORAGE_DOMAIN_ID));
        if (diskId.equals(volumeId)) {
            when(imageDao.get(volumeId)).thenReturn(new Image());
        }
        when(diskDao.get(diskId)).thenReturn(disk);
    }

    private void verifyVolumeDeleted(Guid volumeId) throws Exception {
        verify(managedBlockExecutor).runCommand(eq(ManagedBlockCommand.DELETE_VOLUME),
                argThat(p -> p.getExtraParams().equals(Collections.singletonList(volumeId.toString()))));
        verify(managedBlockStorageDiskUtil).lockImage(volumeId);
    }

    private void verifyVolumeRowsRemoved(Guid volumeId) {
        verify(imageStorageDomainMapDao).remove(volumeId);
        verify(imageDao).remove(volumeId);
        verify(diskImageDynamicDao).remove(volumeId);
    }
}
