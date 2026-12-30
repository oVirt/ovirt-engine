package org.ovirt.engine.core.bll.storage.disk.image;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import org.mockito.stubbing.OngoingStubbing;
import org.ovirt.engine.core.bll.AbstractQueryTest;
import org.ovirt.engine.core.common.businessentities.StorageDomain;
import org.ovirt.engine.core.common.businessentities.StorageDomainType;
import org.ovirt.engine.core.common.businessentities.storage.DiskImage;
import org.ovirt.engine.core.common.businessentities.storage.QcowCompat;
import org.ovirt.engine.core.common.businessentities.storage.QemuImageInfo;
import org.ovirt.engine.core.common.businessentities.storage.VolumeFormat;
import org.ovirt.engine.core.common.errors.EngineError;
import org.ovirt.engine.core.common.errors.EngineException;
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

    private static final String QEMU_INFO_ERROR = "Failed to fetch qemu image info from storage";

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
    public void qcowCompatIsSet() {
        QemuImageInfo qemuImageInfo = new QemuImageInfo();
        qemuImageInfo.setQcowCompat(QcowCompat.QCOW2_V3);
        whenQemuImageInfoIsFetched().thenReturn(qemuImageInfo);

        getQuery().executeQueryCommand();

        QueryReturnValue ret = getQuery().getQueryReturnValue();
        assertTrue(ret.getSucceeded());
        DiskImage disk = ret.getReturnValue();
        assertEquals(QcowCompat.QCOW2_V3, disk.getQcowCompat());
    }

    @Test
    public void underlyingErrorIsReportedWhenQemuImageInfoFails() {
        whenQemuImageInfoIsFetched()
                .thenThrow(new EngineException(EngineError.VolumeDoesNotExist, "Volume does not exist"));

        getQuery().executeQueryCommand();

        QueryReturnValue ret = getQuery().getQueryReturnValue();
        assertFalse(ret.getSucceeded());
        assertNull(ret.getReturnValue());
        assertTrue(ret.getExceptionString().startsWith(QEMU_INFO_ERROR + ": "), ret.getExceptionString());
        assertTrue(ret.getExceptionString().contains("Volume does not exist"), ret.getExceptionString());
    }

    @Test
    public void genericErrorIsReportedWhenQemuImageInfoIsMissing() {
        whenQemuImageInfoIsFetched().thenReturn(null);

        getQuery().executeQueryCommand();

        QueryReturnValue ret = getQuery().getQueryReturnValue();
        assertFalse(ret.getSucceeded());
        assertEquals(QEMU_INFO_ERROR, ret.getExceptionString());
    }

    private OngoingStubbing<QemuImageInfo> whenQemuImageInfoIsFetched() {
        return when(imagesHandler.getQemuImageInfoFromVdsm(
                storagePoolId, storageDomainId, diskId, volumeId, null, true));
    }

    private void mockVdsCommand(VDSCommandType commandType, Object returnValue) {
        VDSReturnValue vdsReturnValue = new VDSReturnValue();
        vdsReturnValue.setSucceeded(true);
        vdsReturnValue.setReturnValue(returnValue);
        when(vdsBroker.runVdsCommand(eq(commandType), any())).thenReturn(vdsReturnValue);
    }
}
