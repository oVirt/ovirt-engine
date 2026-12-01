package org.ovirt.engine.core.bll.storage.disk.managedblock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.ovirt.engine.core.bll.BaseCommandTest;
import org.ovirt.engine.core.bll.storage.disk.managedblock.util.ManagedBlockStorageDiskUtil;
import org.ovirt.engine.core.common.action.AddManagedBlockStorageDiskParameters;
import org.ovirt.engine.core.common.businessentities.StorageDomain;
import org.ovirt.engine.core.common.businessentities.storage.BaseDisk;
import org.ovirt.engine.core.common.businessentities.storage.DiskContentType;
import org.ovirt.engine.core.common.businessentities.storage.DiskImage;
import org.ovirt.engine.core.common.businessentities.storage.ManagedBlockStorage;
import org.ovirt.engine.core.common.businessentities.storage.ManagedBlockStorageDisk;
import org.ovirt.engine.core.common.businessentities.storage.PropagateErrors;
import org.ovirt.engine.core.common.businessentities.storage.VolumeFormat;
import org.ovirt.engine.core.common.config.ConfigValues;
import org.ovirt.engine.core.common.utils.SizeConverter;
import org.ovirt.engine.core.common.utils.managedblock.ManagedBlockExecutor;
import org.ovirt.engine.core.common.utils.managedblock.ManagedBlockReturnValue;
import org.ovirt.engine.core.compat.Guid;
import org.ovirt.engine.core.dao.BaseDiskDao;
import org.ovirt.engine.core.dao.ImageDao;
import org.ovirt.engine.core.dao.ManagedBlockStorageDao;
import org.ovirt.engine.core.dao.StorageDomainDao;
import org.ovirt.engine.core.utils.MockConfigDescriptor;
import org.ovirt.engine.core.utils.MockConfigExtension;

@ExtendWith(MockConfigExtension.class)
public class AddManagedBlockStorageDiskCommandTest extends BaseCommandTest {

    private static final Guid STORAGE_DOMAIN_ID = Guid.newGuid();
    private static final Guid STORAGE_POOL_ID = Guid.newGuid();
    private static final Guid QUOTA_ID = Guid.newGuid();

    @Mock
    private ManagedBlockStorageDao managedBlockStorageDao;

    @Mock
    private ManagedBlockExecutor managedBlockExecutor;

    @Mock
    private BaseDiskDao baseDiskDao;

    @Mock
    private ImageDao imageDao;

    @Mock
    private ManagedBlockStorageDiskUtil managedBlockStorageDiskUtil;

    @Mock
    private StorageDomainDao storageDomainDao;

    @Spy
    @InjectMocks
    private AddManagedBlockStorageDiskCommand<AddManagedBlockStorageDiskParameters> command =
            new AddManagedBlockStorageDiskCommand<>(new AddManagedBlockStorageDiskParameters(), null);

    public static Stream<MockConfigDescriptor<?>> mockConfiguration() {
        return Stream.of(MockConfigDescriptor.of(ConfigValues.PropagateDiskErrors, Boolean.FALSE));
    }

    @BeforeEach
    public void setUp() throws Exception {
        command.getParameters().setStorageDomainId(STORAGE_DOMAIN_ID);
        when(managedBlockStorageDao.get(STORAGE_DOMAIN_ID))
                .thenReturn(new ManagedBlockStorage(STORAGE_DOMAIN_ID, new HashMap<>(), null));
        when(managedBlockExecutor.runCommand(any(), any())).thenReturn(new ManagedBlockReturnValue(0, ""));
        StorageDomain storageDomain = new StorageDomain();
        storageDomain.setId(STORAGE_DOMAIN_ID);
        storageDomain.setStoragePoolId(STORAGE_POOL_ID);
        when(storageDomainDao.get(STORAGE_DOMAIN_ID)).thenReturn(storageDomain);
        doNothing().when(command).refreshAffectedDomain(any());
    }

    @Test
    public void testDiskKeepsMetadata() {
        DiskImage diskInfo = createDiskInfo(DiskContentType.DATA);

        command.executeCommand();

        ManagedBlockStorageDisk disk = savedDisk();
        assertEquals(diskInfo.getId(), disk.getId());
        assertEquals(diskInfo.getId(), disk.getImageId());
        assertEquals("alias", disk.getDiskAlias());
        assertEquals("description", disk.getDiskDescription());
        assertTrue(disk.isShareable());
        assertEquals(DiskContentType.DATA, disk.getContentType());
        assertEquals(PropagateErrors.On, disk.getPropagateErrors());
        assertEquals(QUOTA_ID, disk.getQuotaId());
        assertEquals(VolumeFormat.RAW, disk.getVolumeFormat());
        assertEquals(STORAGE_POOL_ID, disk.getStoragePoolId());
    }

    @Test
    public void testDiskSizeIsRoundedAndFullyAllocated() {
        createDiskInfo(DiskContentType.DATA);

        command.executeCommand();

        // The requested 1.5 GiB is rounded up to 2 GiB, and a new volume is fully allocated
        ManagedBlockStorageDisk disk = savedDisk();
        long expectedSize = SizeConverter.convert(2, SizeConverter.SizeUnit.GiB, SizeConverter.SizeUnit.BYTES)
                .longValue();
        assertEquals(expectedSize, disk.getSize());
        assertEquals(expectedSize, disk.getActualSizeInBytes());
    }

    @Test
    public void testIsoIsKeptAsDataDisk() {
        createDiskInfo(DiskContentType.ISO);

        command.executeCommand();

        assertEquals(DiskContentType.DATA, savedDisk().getContentType());
    }

    private DiskImage createDiskInfo(DiskContentType contentType) {
        DiskImage diskInfo = new DiskImage();
        diskInfo.setId(Guid.newGuid());
        diskInfo.setDiskAlias("alias");
        diskInfo.setDiskDescription("description");
        diskInfo.setSize(SizeConverter.BYTES_IN_GB + SizeConverter.BYTES_IN_GB / 2);
        diskInfo.setShareable(true);
        diskInfo.setContentType(contentType);
        diskInfo.setPropagateErrors(PropagateErrors.On);
        diskInfo.setQuotaId(QUOTA_ID);
        command.getParameters().setDiskInfo(diskInfo);
        return diskInfo;
    }

    private ManagedBlockStorageDisk savedDisk() {
        ArgumentCaptor<BaseDisk> captor = ArgumentCaptor.forClass(BaseDisk.class);
        verify(baseDiskDao).save(captor.capture());
        return (ManagedBlockStorageDisk) captor.getValue();
    }
}
