package org.ovirt.engine.core.bll.storage.backup;

import static org.ovirt.engine.core.bll.storage.disk.image.DisksFilter.ONLY_ACTIVE;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.enterprise.inject.Instance;
import javax.enterprise.inject.Typed;
import javax.inject.Inject;

import org.ovirt.engine.core.bll.InternalCommandAttribute;
import org.ovirt.engine.core.bll.LockMessagesMatchUtil;
import org.ovirt.engine.core.bll.NonTransactiveCommandAttribute;
import org.ovirt.engine.core.bll.SerialChildCommandsExecutionCallback;
import org.ovirt.engine.core.bll.SerialChildExecutingCommand;
import org.ovirt.engine.core.bll.VmCommand;
import org.ovirt.engine.core.bll.context.CommandContext;
import org.ovirt.engine.core.bll.storage.disk.image.DisksFilter;
import org.ovirt.engine.core.bll.storage.disk.image.VolumeBitmapsHelper;
import org.ovirt.engine.core.bll.tasks.interfaces.CommandCallback;
import org.ovirt.engine.core.common.AuditLogType;
import org.ovirt.engine.core.common.action.LockProperties;
import org.ovirt.engine.core.common.action.ReconcileVmCheckpointsParameters;
import org.ovirt.engine.core.common.businessentities.VmCheckpoint;
import org.ovirt.engine.core.common.businessentities.storage.DiskImage;
import org.ovirt.engine.core.common.errors.EngineMessage;
import org.ovirt.engine.core.common.locks.LockingGroup;
import org.ovirt.engine.core.common.utils.Pair;
import org.ovirt.engine.core.compat.Guid;
import org.ovirt.engine.core.dal.dbbroker.auditloghandling.AuditLogDirector;
import org.ovirt.engine.core.dao.DiskDao;
import org.ovirt.engine.core.dao.DiskImageDao;
import org.ovirt.engine.core.dao.VmCheckpointDao;
import org.ovirt.engine.core.utils.transaction.TransactionSupport;

/**
 * Reconciles the checkpoints of a down VM with the bitmaps on its disks - run when the VM went
 * down uncleanly (a host crash leaves the bitmaps of its VMs unflushed, and the checkpoint
 * metadata in libvirt dies with the domain).
 * <p>
 * For every disk the on-disk bitmaps are compared against the engine's checkpoints: orphan bitmaps
 * and inconsistent checkpoint bitmaps are removed, and the checkpoints that have no usable bitmap
 * left are removed from the database - so the chain that remains is fully usable. This is the only
 * command that looks at the bitmaps actually on disk.
 * <p>
 * The bitmap removals run as RemoveVolumeBitmap children, one checkpoint at a time, and the VM lock
 * is held for the whole lifetime of the command - so a VM start cannot slip in between. A failed
 * reconcile is not fatal for the VM: the lock is released, whatever is left broken is reported by
 * the on-demand checks when the next backup or resize runs, and a later reconcile can finish the
 * job - it is idempotent over the state it finds on disk.
 */
@InternalCommandAttribute
@NonTransactiveCommandAttribute
public class ReconcileVmCheckpointsCommand<T extends ReconcileVmCheckpointsParameters> extends VmCommand<T>
        implements SerialChildExecutingCommand {

    @Inject
    private VmCheckpointDao vmCheckpointDao;
    @Inject
    private DiskDao diskDao;
    @Inject
    private DiskImageDao diskImageDao;
    @Inject
    private VolumeBitmapsHelper volumeBitmapsHelper;
    @Inject
    private AuditLogDirector auditLogDirector;
    @Inject
    @Typed(SerialChildCommandsExecutionCallback.class)
    private Instance<SerialChildCommandsExecutionCallback> callbackProvider;

    public ReconcileVmCheckpointsCommand(T parameters, CommandContext cmdContext) {
        super(parameters, cmdContext);
    }

    public ReconcileVmCheckpointsCommand(Guid commandId) {
        super(commandId);
    }

    @Override
    protected void executeVmCommand() {
        if (!getVm().isDown()) {
            log.info("VM '{}' is not down, skipping the checkpoints reconciliation", getVmId());
            setSucceeded(true);
            return;
        }

        Set<VmCheckpoint> checkpoints = new HashSet<>(vmCheckpointDao.getAllForVm(getVmId()));
        // Which disks each checkpoint was created with a bitmap on - the same for every disk,
        // so hoisted out of the per-disk loop.
        Map<Guid, Set<Guid>> checkpointDiskIds = checkpoints.stream()
                .collect(Collectors.toMap(VmCheckpoint::getId,
                        checkpoint -> vmCheckpointDao.getDisksByCheckpointId(checkpoint.getId()).stream()
                                .map(DiskImage::getId)
                                .collect(Collectors.toSet())));
        Set<String> checkpointBitmapNames = checkpoints.stream()
                .map(checkpoint -> checkpoint.getId().toString())
                .collect(Collectors.toSet());

        // Every volume of every disk of a chain is scanned: a leftover on a consistent disk would
        // be an orphan no later reconciliation would clean up, and an orphan in-use bitmap would
        // otherwise block the disk forever.
        Set<String> orphanBitmaps = new HashSet<>();
        Set<Guid> brokenCheckpoints = new HashSet<>();
        List<DiskImage> activeDisks = DisksFilter.filterImageDisks(diskDao.getAllForVm(getVmId()), ONLY_ACTIVE);
        for (DiskImage diskImage : activeDisks) {
            Set<Guid> removed = volumeBitmapsHelper.reconcileDisk(
                    getStoragePoolId(),
                    diskImage,
                    checkpoints,
                    // A checkpoint only has a bitmap on the disks its backup covered - a bitmap
                    // missing on a disk it never covered is not broken by itself.
                    checkpoint -> checkpointDiskIds.getOrDefault(checkpoint.getId(), Collections.emptySet())
                            .contains(diskImage.getId()),
                    (volume, bitmapName) -> {
                        if (!checkpointBitmapNames.contains(bitmapName)) {
                            orphanBitmaps.add(bitmapName);
                        }
                    });
            if (removed == null) {
                log.warn("Could not query the bitmaps of VM '{}' disk '{}', skipping this disk",
                        getVmId(), diskImage.getId());
                continue;
            }
            brokenCheckpoints.addAll(removed);
        }

        if (brokenCheckpoints.isEmpty() && orphanBitmaps.isEmpty()) {
            log.info("The checkpoints of VM '{}' are consistent, nothing to reconcile", getVmId());
            setSucceeded(true);
            return;
        }

        getParameters().setReconcilingCheckpoints(brokenCheckpoints.stream()
                .map(this::findCheckpoint)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(ArrayList::new)));
        getParameters().setOrphanBitmaps(new ArrayList<>(orphanBitmaps));
        persistCommandIfNeeded();
        setSucceeded(true);
    }

    @Override
    public boolean performNextOperation(int completedChildCount) {
        ReconcileVmCheckpointsParameters parameters = getParameters();
        if (parameters.getCompletedBitmapsCount() == parameters.getBitmapsCount()) {
            List<VmCheckpoint> removedCheckpoints = parameters.getReconcilingCheckpoints();
            log.info("All broken checkpoints of VM '{}' were reconciled", getVmName());
            TransactionSupport.executeInNewTransaction(() -> {
                // Leaf-first: a child is always deeper than its parent and created after it, so
                // removing the deepest first leaves nothing to re-point - no in-memory entity of
                // the batch can carry a stale parentId (see removeCheckpointFromDb).
                removedCheckpoints.stream()
                        .sorted(Comparator.comparing(VmCheckpoint::getCreationDate,
                                Comparator.nullsFirst(Comparator.naturalOrder())).reversed())
                        .forEach(this::removeCheckpointFromDb);
                return null;
            });
            log.warn("Reconciled the checkpoints of VM '{}' after an unclean shutdown: "
                    + "removed checkpoint(s) '{}'",
                    getVmId(),
                    removedCheckpoints.stream().map(VmCheckpoint::getId).collect(Collectors.toList()));
            addCustomValue("checkpointId", removedCheckpoints.stream()
                    .map(cp -> cp.getId().toString())
                    .collect(Collectors.joining(", ")));
            addCustomValue("bitmaps", Stream.concat(
                    removedCheckpoints.stream().map(cp -> cp.getId().toString()),
                    parameters.getOrphanBitmaps().stream())
                    .collect(Collectors.joining(", ")));
            addCustomValue("VmName", getVmName());
            auditLogDirector.log(this, AuditLogType.VM_CHECKPOINT_BITMAPS_REMOVED);
            return false;
        }
        removeNextBitmap(parameters);
        parameters.advanceToNextBitmap();
        persistCommandIfNeeded();
        return true;
    }

    /**
     * Removes the next bitmap: a broken checkpoint's bitmap from every volume of the disks its
     * backup covered, or an orphan from the volumes of all the VM's disks - it is not known which
     * disk an orphan belongs to, and a leftover on any volume would stay there forever.
     */
    private void removeNextBitmap(ReconcileVmCheckpointsParameters parameters) {
        int completed = parameters.getCompletedBitmapsCount();
        if (completed < parameters.getReconcilingCheckpoints().size()) {
            VmCheckpoint checkpoint = parameters.getReconcilingCheckpoints().get(completed);
            for (DiskImage diskImage : vmCheckpointDao.getDisksByCheckpointId(checkpoint.getId())) {
                removeBitmapFromDiskChain(diskImage, checkpoint.getId().toString());
            }
        } else {
            String orphan = parameters.getOrphanBitmaps().get(completed
                    - parameters.getReconcilingCheckpoints().size());
            for (DiskImage diskImage : DisksFilter.filterImageDisks(
                    diskDao.getAllForVm(getVmId()), ONLY_ACTIVE)) {
                removeBitmapFromDiskChain(diskImage, orphan);
            }
        }
    }

    private void removeBitmapFromDiskChain(DiskImage diskImage, String bitmapName) {
        for (DiskImage volume : diskImageDao.getAllSnapshotsForLeaf(diskImage.getImageId())) {
            if (!volume.isQcowFormat()) {
                continue;
            }
            removeDiskBitmap(volume, bitmapName);
        }
    }

    private VmCheckpoint findCheckpoint(Guid checkpointId) {
        return vmCheckpointDao.get(checkpointId);
    }

    @Override
    protected void setActionMessageParameters() {
        addValidationMessage(EngineMessage.VAR__ACTION__UPDATE);
        addValidationMessage(EngineMessage.VAR__TYPE__VM);
    }

    /**
     * The lock must span the whole lifetime of the command, the asynchronous bitmap removal
     * children included - a VM start must not slip in between the dispatch of a bitmap removal
     * and its completion on storage.
     */
    @Override
    protected LockProperties applyLockProperties(LockProperties lockProperties) {
        return lockProperties.withScope(LockProperties.Scope.Command);
    }

    /**
     * Exclusive, not shared: shared locks are compatible with each other, so a cold backup or
     * DeleteAllVmCheckpoints (both shared) could otherwise run concurrently with the reconcile
     * and race it on the same bitmaps. The VM is down and nothing needs to run alongside a
     * repair, so nothing else may hold the key while it runs.
     */
    @Override
    protected Map<String, Pair<String, String>> getExclusiveLocks() {
        return Collections.singletonMap(getParameters().getVmId().toString(),
                LockMessagesMatchUtil.makeLockingPair(LockingGroup.VM, EngineMessage.ACTION_TYPE_FAILED_VM_IS_LOCKED));
    }

    @Override
    public boolean ignoreChildCommandFailure() {
        // A repair after a crash: when a single bitmap cannot be removed, the remaining
        // checkpoints are still repaired - a half-repaired chain beats a whole broken one.
        return true;
    }

    @Override
    public CommandCallback getCallback() {
        return callbackProvider.get();
    }
}
