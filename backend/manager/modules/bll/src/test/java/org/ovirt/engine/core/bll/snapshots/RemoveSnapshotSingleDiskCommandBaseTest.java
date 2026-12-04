package org.ovirt.engine.core.bll.snapshots;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Set;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.ovirt.engine.core.bll.BaseCommandTest;
import org.ovirt.engine.core.bll.context.CommandContext;
import org.ovirt.engine.core.bll.context.EngineContext;
import org.ovirt.engine.core.bll.storage.disk.image.ImagesHandler;
import org.ovirt.engine.core.common.action.RemoveSnapshotSingleDiskParameters;
import org.ovirt.engine.core.common.businessentities.Snapshot;
import org.ovirt.engine.core.common.businessentities.VM;
import org.ovirt.engine.core.common.businessentities.storage.DiskImage;
import org.ovirt.engine.core.common.businessentities.storage.Image;
import org.ovirt.engine.core.common.businessentities.storage.ImageStatus;
import org.ovirt.engine.core.compat.Guid;
import org.ovirt.engine.core.dao.BaseDiskDao;
import org.ovirt.engine.core.dao.DiskImageDao;
import org.ovirt.engine.core.dao.ImageDao;
import org.ovirt.engine.core.dao.SnapshotDao;
import org.ovirt.engine.core.utils.lock.LockManager;

class RemoveSnapshotSingleDiskCommandBaseTest extends BaseCommandTest {
    private final RemoveSnapshotSingleDiskParameters parameters =
            new RemoveSnapshotSingleDiskParameters(Guid.newGuid(), Guid.newGuid());

    @Spy
    @InjectMocks
    private ColdMergeSnapshotSingleDiskCommand<RemoveSnapshotSingleDiskParameters> command =
            new ColdMergeSnapshotSingleDiskCommand<>(parameters, new CommandContext(new EngineContext()));

    @Mock
    private BaseDiskDao baseDiskDao;
    @Mock
    private DiskImageDao diskImageDao;
    @Mock
    private ImageDao imageDao;
    @Mock
    private SnapshotDao snapshotDao;
    @Mock
    private ImagesHandler imagesHandler;
    @Mock
    private LockManager lockManager;

    @ParameterizedTest
    @CsvSource({"true,LOCKED", "false,OK"})
    void backwardMergeHonorsLeaveLocked(boolean leaveLocked, ImageStatus expectedStatus) {
        DiskImage base = new DiskImage();
        base.setImageId(parameters.getImageId());
        base.setVmSnapshotId(Guid.newGuid());
        base.setImageStatus(ImageStatus.LOCKED);
        Image survivor = base.getImage();

        DiskImage top = new DiskImage();
        Guid removedImageId = Guid.newGuid();
        top.setImageId(removedImageId);
        top.setVmSnapshotId(Guid.newGuid());
        parameters.setDestinationImageId(removedImageId);
        parameters.setLeaveLocked(leaveLocked);

        when(diskImageDao.get(base.getImageId())).thenReturn(base);
        when(diskImageDao.get(removedImageId)).thenReturn(top);
        when(snapshotDao.get(any(Guid.class))).thenReturn(new Snapshot());
        when(imagesHandler.prepareSnapshotConfigWithAlternateImage(any(), any(), any(), any()))
                .thenAnswer(returnsFirstArg());
        when(imagesHandler.prepareSnapshotConfigWithoutImageSingleImage(any(), any(), any()))
                .thenAnswer(returnsFirstArg());
        doReturn(new VM()).when(command).getVm();
        doNothing().when(command).updateDiskImageDynamic(any(), any());

        command.syncDbRecords(new DiskImage(), Set.of(removedImageId), true);

        assertEquals(expectedStatus, survivor.getStatus());
        verify(imageDao).update(survivor);
    }
}
