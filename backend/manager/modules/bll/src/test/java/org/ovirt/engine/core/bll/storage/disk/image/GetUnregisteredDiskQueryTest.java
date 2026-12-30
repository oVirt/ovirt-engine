package org.ovirt.engine.core.bll.storage.disk.image;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.util.Collections;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.ovirt.engine.core.bll.AbstractQueryTest;
import org.ovirt.engine.core.common.businessentities.StorageDomain;
import org.ovirt.engine.core.common.businessentities.StorageDomainType;
import org.ovirt.engine.core.common.businessentities.StoragePool;
import org.ovirt.engine.core.common.businessentities.storage.DiskImage;
import org.ovirt.engine.core.common.businessentities.storage.QcowCompat;
import org.ovirt.engine.core.common.businessentities.storage.QemuImageInfo;
import org.ovirt.engine.core.common.businessentities.storage.VolumeFormat;
import org.ovirt.engine.core.common.interfaces.VDSBrokerFrontend;
import org.ovirt.engine.core.common.queries.GetUnregisteredDiskQueryParameters;
import org.ovirt.engine.core.common.queries.QueryReturnValue;
import org.ovirt.engine.core.common.vdscommands.VDSCommandType;
import org.ovirt.engine.core.common.vdscommands.VDSReturnValue;
import org.ovirt.engine.core.compat.Guid;
import org.ovirt.engine.core.dao.StorageDomainDao;
import org.ovirt.engine.core.dao.StoragePoolDao;

@MockitoSettings(strictness = Strictness.LENIENT)
public class GetUnregisteredDiskQueryTest extends
        AbstractQueryTest<GetUnregisteredDiskQueryParameters, GetUnregisteredDiskQuery<GetUnregisteredDiskQueryParameters>> {

    @Mock
    private StorageDomainDao storageDomainDao;

    @Mock
    private StoragePoolDao storagePoolDao;

    @Mock
    private ImagesHandler imagesHandler;

    @Mock
    private MetadataDiskDescriptionHandler metadataDiskDescriptionHandler;

    @Mock
    private VDSBrokerFrontend vdsBroker;

    private final Guid storagePoolId = Guid.newGuid();
    private final Guid storageDomainId = Guid.newGuid();
    private final Guid diskId = Guid.newGuid();
    private final Guid volumeId = Guid.newGuid();
    private final Guid spmId = Guid.newGuid();

    @Override
    @BeforeEach
    public void setUp() throws Exception {
        super.setUp();

        when(getQueryParameters().getStoragePoolId()).thenReturn(storagePoolId);
        when(getQueryParameters().getStorageDomainId()).thenReturn(storageDomainId);
        when(getQueryParameters().getDiskId()).thenReturn(diskId);

        StorageDomain storageDomain = new StorageDomain();
        storageDomain.setStorageDomainType(StorageDomainType.Data);
        when(storageDomainDao.get(storageDomainId)).thenReturn(storageDomain);

        DiskImage diskImage = new DiskImage();
        diskImage.setId(diskId);
        diskImage.setVolumeFormat(VolumeFormat.COW);
        mockVdsCommand(VDSCommandType.GetVolumesList, Collections.singletonList(volumeId));
        mockVdsCommand(VDSCommandType.GetImageInfo, diskImage);
    }

    @Test
    public void qemuImageInfoIsFetchedOnSpm() {
        StoragePool storagePool = new StoragePool();
        storagePool.setSpmVdsId(spmId);
        when(storagePoolDao.get(storagePoolId)).thenReturn(storagePool);
        mockQemuImageInfo(spmId);

        assertQcowCompatIsSet();
    }

    @Test
    public void anyHostIsUsedWhenThereIsNoSpm() {
        StoragePool storagePool = new StoragePool();
        when(storagePoolDao.get(storagePoolId)).thenReturn(storagePool);
        mockQemuImageInfo(null);

        storagePool.setSpmVdsId(Guid.Empty);
        assertQcowCompatIsSet();

        storagePool.setSpmVdsId(null);
        assertQcowCompatIsSet();
    }

    private void assertQcowCompatIsSet() {
        getQuery().executeQueryCommand();

        QueryReturnValue ret = getQuery().getQueryReturnValue();
        assertTrue(ret.getSucceeded(), ret.getExceptionString());
        DiskImage disk = ret.getReturnValue();
        assertEquals(QcowCompat.QCOW2_V3, disk.getQcowCompat());
    }

    private void mockQemuImageInfo(Guid vdsId) {
        QemuImageInfo qemuImageInfo = new QemuImageInfo();
        qemuImageInfo.setQcowCompat(QcowCompat.QCOW2_V3);
        when(imagesHandler.getQemuImageInfoFromVdsm(
                storagePoolId, storageDomainId, diskId, volumeId, vdsId, true)).thenReturn(qemuImageInfo);
    }

    private void mockVdsCommand(VDSCommandType commandType, Object returnValue) {
        VDSReturnValue vdsReturnValue = new VDSReturnValue();
        vdsReturnValue.setSucceeded(true);
        vdsReturnValue.setReturnValue(returnValue);
        when(vdsBroker.runVdsCommand(eq(commandType), any())).thenReturn(vdsReturnValue);
    }
}
