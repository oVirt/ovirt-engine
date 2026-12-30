package org.ovirt.engine.core.bll.snapshots;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.ovirt.engine.core.bll.BaseCommandTest;
import org.ovirt.engine.core.bll.context.CommandContext;
import org.ovirt.engine.core.bll.tasks.CommandCoordinatorUtil;
import org.ovirt.engine.core.common.action.ActionType;
import org.ovirt.engine.core.common.action.MergeParameters;
import org.ovirt.engine.core.common.action.RemoveSnapshotSingleDiskParameters;
import org.ovirt.engine.core.common.action.RemoveSnapshotSingleDiskStep;
import org.ovirt.engine.core.common.businessentities.storage.DiskImage;
import org.ovirt.engine.core.common.config.ConfigValues;
import org.ovirt.engine.core.compat.Guid;
import org.ovirt.engine.core.dao.DiskImageDao;
import org.ovirt.engine.core.utils.MockConfigDescriptor;
import org.ovirt.engine.core.utils.MockConfigExtension;
import org.ovirt.engine.core.utils.MockedConfig;

/** A test case for the {@link RemoveSnapshotSingleDiskLiveCommand} class. */
@ExtendWith(MockConfigExtension.class)
public class RemoveSnapshotSingleDiskLiveCommandTest extends BaseCommandTest {

    @Spy
    @InjectMocks
    private RemoveSnapshotSingleDiskLiveCommand<RemoveSnapshotSingleDiskParameters> cmd =
            new RemoveSnapshotSingleDiskLiveCommand<>(
                    new RemoveSnapshotSingleDiskParameters(Guid.newGuid()),
                    CommandContext.createContext("context"));

    @Mock
    private CommandCoordinatorUtil commandCoordinatorUtil;

    @Mock
    private DiskImageDao diskImageDao;

    public static Stream<MockConfigDescriptor<?>> unlimited() {
        return Stream.of(MockConfigDescriptor.of(ConfigValues.LiveMergeMaxRatePerDiskInMiB, 0));
    }

    public static Stream<MockConfigDescriptor<?>> limited() {
        return Stream.of(MockConfigDescriptor.of(ConfigValues.LiveMergeMaxRatePerDiskInMiB, 100));
    }

    @Test
    @MockedConfig("unlimited")
    public void mergeWithoutLimit() {
        assertEquals(0, runMergeStep().getBandwidth());
    }

    @Test
    @MockedConfig("limited")
    public void mergeWithLimit() {
        assertEquals(100, runMergeStep().getBandwidth());
    }

    private MergeParameters runMergeStep() {
        DiskImage image = new DiskImage();
        image.setStorageIds(List.of(Guid.newGuid()));
        when(diskImageDao.get(any())).thenReturn(image);
        doReturn(image).when(cmd).getActiveDiskImage();
        doNothing().when(cmd).persistCommand(any(), anyBoolean());
        cmd.getParameters().setChildCommands(new HashMap<>());
        cmd.getParameters().setCommandStep(RemoveSnapshotSingleDiskStep.MERGE);

        assertTrue(cmd.performNextOperation(0));

        ArgumentCaptor<MergeParameters> captor = ArgumentCaptor.forClass(MergeParameters.class);
        verify(commandCoordinatorUtil).executeAsyncCommand(eq(ActionType.Merge), captor.capture(), any());
        return captor.getValue();
    }
}
