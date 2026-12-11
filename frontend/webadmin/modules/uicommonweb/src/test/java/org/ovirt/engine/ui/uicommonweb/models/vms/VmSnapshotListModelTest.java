package org.ovirt.engine.ui.uicommonweb.models.vms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collections;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.ovirt.engine.core.common.action.ActionReturnValue;
import org.ovirt.engine.core.common.action.ActionType;
import org.ovirt.engine.core.common.businessentities.Snapshot;
import org.ovirt.engine.core.common.businessentities.Snapshot.SnapshotStatus;
import org.ovirt.engine.core.common.businessentities.Snapshot.SnapshotType;
import org.ovirt.engine.core.common.businessentities.VM;
import org.ovirt.engine.core.common.businessentities.VMStatus;
import org.ovirt.engine.core.compat.Guid;
import org.ovirt.engine.ui.frontend.AsyncQuery;
import org.ovirt.engine.ui.frontend.Frontend;
import org.ovirt.engine.ui.uicommonweb.UICommand;
import org.ovirt.engine.ui.uicommonweb.models.Model;
import org.ovirt.engine.ui.uicompat.FrontendActionAsyncResult;
import org.ovirt.engine.ui.uicompat.IFrontendActionAsyncCallback;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class VmSnapshotListModelTest extends BaseVmListModelTest {

    @Mock(answer = Answers.RETURNS_DEEP_STUBS)
    UnitVmModel model;

    @Captor
    ArgumentCaptor<AsyncQuery<Boolean>> nameCheck;

    @Captor
    ArgumentCaptor<AsyncQuery<VM>> configuration;

    @Captor
    ArgumentCaptor<IFrontendActionAsyncCallback> cloneCompletion;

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
        UICommand confirmClone = snapshots.getConfirmWindow().getDefaultCommand();

        snapshots.setEntity(null);
        confirmClone.execute();

        assertNull(snapshots.getWindow());
    }

    @ParameterizedTest
    @CsvSource({"false, true", "true, false", "true, true"})
    void confirmCloneAfterRefreshRequiresSameVmAndSnapshot(boolean sameVm, boolean sameSnapshot) {
        VmSnapshotListModel snapshots = new VmSnapshotListModel();
        VM vm = new VM();
        vm.setId(Guid.newGuid());
        snapshots.setEntity(vm);
        Snapshot original = regularSnapshot(SnapshotStatus.OK);
        original.setVmId(vm.getId());
        original.setMemoryDiskId(Guid.newGuid());
        snapshots.setItems(Collections.singletonList(original));
        snapshots.getCloneTemplateCommand().execute();
        UICommand confirm = snapshots.getConfirmWindow().getDefaultCommand();

        VM refreshedVm = new VM();
        refreshedVm.setId(sameVm ? vm.getId() : Guid.newGuid());
        snapshots.setEntity(refreshedVm);
        Snapshot refreshed = regularSnapshot(SnapshotStatus.OK);
        refreshed.setId(sameSnapshot ? original.getId() : Guid.newGuid());
        refreshed.setVmId(original.getVmId());
        snapshots.setItems(Collections.singletonList(refreshed));
        confirm.execute();

        assertEquals(sameVm && sameSnapshot, snapshots.getWindow() != null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"OnNewTemplate", "OnCloneVM"})
    void submittingCloneAfterSelectingAnotherSnapshotClosesDialog(String command) {
        VmSnapshotListModel snapshots = new VmSnapshotListModel();
        snapshots.setEntity(new VM());
        Snapshot original = regularSnapshot(SnapshotStatus.OK);
        doReturn(command.equals("OnNewTemplate") //$NON-NLS-1$
                ? new NewTemplateVmModelBehavior(original.getId())
                : new CloneVmFromSnapshotModelBehavior(original.getId())).when(model).getBehavior();
        snapshots.setWindow(model);
        snapshots.setItems(Collections.singletonList(regularSnapshot(SnapshotStatus.OK)));

        new UICommand(command, snapshots).execute();

        assertNull(snapshots.getWindow());
    }

    @Test
    void clearingVmDuringTemplateNameCheckCancelsClone() {
        VmSnapshotListModel snapshots = new VmSnapshotListModel();
        snapshots.setEntity(new VM());
        Snapshot original = regularSnapshot(SnapshotStatus.OK);
        snapshots.setItems(Collections.singletonList(original));
        snapshots.setWindow(model);
        doReturn(new NewTemplateVmModelBehavior(original.getId())).when(model).getBehavior();
        when(model.validate(false)).thenReturn(true);
        when(model.getIsSubTemplate().getEntity()).thenReturn(false);

        new UICommand("OnNewTemplate", snapshots).execute(); //$NON-NLS-1$
        verify(adp).isTemplateNameUnique(nameCheck.capture(), any(), any());
        snapshots.setEntity(null);
        nameCheck.getValue().getAsyncCallback().onSuccess(true);

        assertNull(snapshots.getWindow());
    }

    @Test
    void completingTemplateCloneLeavesReplacementDialogOpen() {
        VmSnapshotListModel snapshots = new VmSnapshotListModel();
        VM vm = new VM();
        snapshots.setEntity(vm);
        Snapshot original = regularSnapshot(SnapshotStatus.OK);
        snapshots.setItems(Collections.singletonList(original));
        NewTemplateVmModelBehavior behavior = new NewTemplateVmModelBehavior(original.getId());
        behavior.setVm(vm);
        doReturn(behavior).when(model).getBehavior();
        when(model.validate(false)).thenReturn(true);
        when(model.getIsSubTemplate().getEntity()).thenReturn(true);
        snapshots.setWindow(model);
        new UICommand("OnNewTemplate", snapshots).execute(); //$NON-NLS-1$

        ActionType action = ActionType.AddVmTemplateFromSnapshot;
        verify(Frontend.getInstance()).runAction(eq(action), any(), cloneCompletion.capture());
        Model replacement = new Model();
        snapshots.setWindow(replacement);
        ActionReturnValue result = new ActionReturnValue();
        result.setSucceeded(true);
        cloneCompletion.getValue().executed(new FrontendActionAsyncResult(action, null, result));

        verify(model).stopProgress();
        assertSame(replacement, snapshots.getWindow());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void completingVmCloneAfterDialogClosed(boolean openReplacement) {
        VmSnapshotListModel snapshots = new VmSnapshotListModel();
        VM vm = new VM();
        snapshots.setEntity(vm);
        Snapshot snapshot = regularSnapshot(SnapshotStatus.OK);
        snapshots.setItems(Collections.singletonList(snapshot));
        CloneVmFromSnapshotModelBehavior behavior = new CloneVmFromSnapshotModelBehavior(snapshot.getId());
        behavior.setVm(vm);
        doReturn(behavior).when(model).getBehavior();
        when(model.validate()).thenReturn(true);
        snapshots.setWindow(model);
        new UICommand("OnCloneVM", snapshots).execute(); //$NON-NLS-1$
        verify(adp).isVmNameUnique(nameCheck.capture(), any(), any());
        nameCheck.getValue().getAsyncCallback().onSuccess(true);

        ActionType action = ActionType.AddVmFromSnapshot;
        verify(Frontend.getInstance()).runAction(eq(action), any(), cloneCompletion.capture());
        Model replacement = new Model();
        replacement.startProgress();
        Model expectedWindow = openReplacement ? replacement : null;
        snapshots.setWindow(expectedWindow);
        ActionReturnValue result = new ActionReturnValue();
        result.setSucceeded(true);
        cloneCompletion.getValue().executed(new FrontendActionAsyncResult(action, null, result));

        assertSame(expectedWindow, snapshots.getWindow());
        assertNotNull(replacement.getProgress());
        verify(model).stopProgress();
    }

    @Test
    void earlierVmConfigurationReplyLeavesNewCloneDialogAlone() {
        VmSnapshotListModel snapshots = new VmSnapshotListModel();
        snapshots.setEntity(new VM());
        Snapshot original = regularSnapshot(SnapshotStatus.OK);
        snapshots.setItems(Collections.singletonList(original));
        snapshots.getCloneVmCommand().execute();
        verify(adp).getVmConfigurationBySnapshot(configuration.capture(), eq(original.getId()));

        snapshots.setWindow(null);
        snapshots.setItems(Collections.singletonList(regularSnapshot(SnapshotStatus.OK)));
        snapshots.getCloneVmCommand().execute();
        UnitVmModel nextDialog = (UnitVmModel) snapshots.getWindow();
        configuration.getValue().getAsyncCallback().onSuccess(new VM());

        assertSame(nextDialog, snapshots.getWindow());
        assertNull(((CloneVmFromSnapshotModelBehavior) nextDialog.getBehavior()).getVm());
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
        snapshot.setId(Guid.newGuid());
        snapshot.setVmId(Guid.Empty);
        snapshot.setType(SnapshotType.REGULAR);
        snapshot.setStatus(status);
        return snapshot;
    }
}
