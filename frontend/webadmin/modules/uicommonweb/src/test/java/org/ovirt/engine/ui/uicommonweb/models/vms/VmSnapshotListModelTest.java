package org.ovirt.engine.ui.uicommonweb.models.vms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Answers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.ovirt.engine.core.common.businessentities.Snapshot;
import org.ovirt.engine.core.common.businessentities.Snapshot.SnapshotStatus;
import org.ovirt.engine.core.common.businessentities.Snapshot.SnapshotType;
import org.ovirt.engine.core.common.businessentities.VM;
import org.ovirt.engine.core.common.businessentities.VMStatus;
import org.ovirt.engine.core.compat.Guid;
import org.ovirt.engine.ui.uicommonweb.UICommand;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class VmSnapshotListModelTest extends BaseVmListModelTest {

    @Mock(answer = Answers.RETURNS_DEEP_STUBS)
    UnitVmModel model;

    @BeforeEach
    public void setUp() {
        setUpUnitVmModelExpectations(model);
    }

    @Test
    public void testBuildVmOnClone() {
        VM vm = new VM();

        VmSnapshotListModel.buildVmOnClone(model, vm);

        verifyBuiltVm(vm);
    }

    @Test
    void clearingVmDisablesCloneActionsForSelectedSnapshot() {
        VmSnapshotListModel snapshots = new VmSnapshotListModel();
        snapshots.setEntity(new VM());
        Snapshot snapshot = regularSnapshot(SnapshotStatus.OK);
        snapshots.setItems(Collections.singletonList(snapshot));

        assertTrue(snapshots.getCloneVmCommand().getIsExecutionAllowed());
        assertTrue(snapshots.getCloneTemplateCommand().getIsExecutionAllowed());

        snapshots.setEntity(null);

        assertFalse(snapshots.getCloneVmCommand().getIsExecutionAllowed());
        assertFalse(snapshots.getCloneTemplateCommand().getIsExecutionAllowed());
    }

    @Test
    void confirmingCloneAfterClearingVmDoesNotStartClone() {
        VmSnapshotListModel snapshots = new VmSnapshotListModel();
        snapshots.setEntity(new VM());
        Snapshot snapshot = regularSnapshot(SnapshotStatus.OK);
        snapshot.setMemoryDiskId(Guid.newGuid());
        snapshots.setItems(Collections.singletonList(snapshot));
        snapshots.getCloneVmCommand().execute();
        UICommand confirmClone = snapshots.getConfirmWindow().getCommands().stream()
                .filter(UICommand::getIsDefault)
                .findFirst()
                .orElseThrow();

        snapshots.setEntity(null);
        confirmClone.execute();

        assertNull(snapshots.getWindow());
    }

    @ParameterizedTest
    @EnumSource(value = VMStatus.class, names = {"Down", "Suspended", "Up"})
    void previewCommitAndUndoDependOnVmState(VMStatus status) {
        VmSnapshotListModel snapshots = new VmSnapshotListModel();
        VM vm = new VM();
        vm.setStatus(status);
        snapshots.setEntity(vm);
        snapshots.setItems(Collections.singletonList(regularSnapshot(SnapshotStatus.IN_PREVIEW)));

        boolean canApplyPreview = status == VMStatus.Down || status == VMStatus.Suspended;
        assertEquals(canApplyPreview, snapshots.getCommitCommand().getIsExecutionAllowed());
        assertEquals(canApplyPreview, snapshots.getUndoCommand().getIsExecutionAllowed());
    }

    private static Snapshot regularSnapshot(SnapshotStatus status) {
        Snapshot snapshot = new Snapshot();
        snapshot.setType(SnapshotType.REGULAR);
        snapshot.setStatus(status);
        return snapshot;
    }
}
