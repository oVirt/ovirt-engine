package org.ovirt.engine.core.bll.storage.disk.managedblock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.ovirt.engine.core.bll.interfaces.BackendInternal;
import org.ovirt.engine.core.common.action.ActionReturnValue;
import org.ovirt.engine.core.common.action.ActionType;
import org.ovirt.engine.core.common.action.DisconnectManagedBlockStorageDeviceParameters;
import org.ovirt.engine.core.common.businessentities.StorageDomain;
import org.ovirt.engine.core.common.businessentities.storage.ManagedBlockStorageDisk;
import org.ovirt.engine.core.common.businessentities.storage.StorageType;
import org.ovirt.engine.core.compat.Guid;
import org.ovirt.engine.core.dao.StorageDomainDao;

@ExtendWith(MockitoExtension.class)
public class ManagedBlockStorageCommandUtilTest {

    @Mock
    private BackendInternal backend;

    @Mock
    private StorageDomainDao storageDomainDao;

    @InjectMocks
    private ManagedBlockStorageCommandUtil util;

    @Test
    public void testDisconnectUsesVolumeId() {
        // A disk whose volume id differs from the disk id, e.g. after a qcow2 upload was converted
        Guid storageDomainId = Guid.newGuid();
        Guid vdsId = Guid.newGuid();
        ManagedBlockStorageDisk disk = new ManagedBlockStorageDisk();
        disk.setId(Guid.newGuid());
        disk.setImageId(Guid.newGuid());
        disk.setStorageIds(Collections.singletonList(storageDomainId));

        StorageDomain storageDomain = new StorageDomain();
        storageDomain.setStorageType(StorageType.MANAGED_BLOCK_STORAGE);
        when(storageDomainDao.get(storageDomainId)).thenReturn(storageDomain);
        ActionReturnValue returnValue = new ActionReturnValue();
        returnValue.setSucceeded(true);
        when(backend.runInternalAction(eq(ActionType.DisconnectManagedBlockStorageDevice), any()))
                .thenReturn(returnValue);

        assertTrue(util.disconnectManagedBlockStorageDeviceFromHost(disk, vdsId));

        ArgumentCaptor<DisconnectManagedBlockStorageDeviceParameters> params =
                ArgumentCaptor.forClass(DisconnectManagedBlockStorageDeviceParameters.class);
        verify(backend).runInternalAction(eq(ActionType.DisconnectManagedBlockStorageDevice), params.capture());
        assertEquals(disk.getImageId(), params.getValue().getDiskId());
        assertEquals(storageDomainId, params.getValue().getStorageDomainId());
        assertEquals(vdsId, params.getValue().getVdsId());
    }
}
