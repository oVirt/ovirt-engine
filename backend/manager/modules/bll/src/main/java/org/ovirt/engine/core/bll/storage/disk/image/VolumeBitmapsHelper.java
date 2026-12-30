package org.ovirt.engine.core.bll.storage.disk.image;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import javax.inject.Inject;
import javax.inject.Singleton;

import org.ovirt.engine.core.bll.storage.utils.VdsCommandsHelper;
import org.ovirt.engine.core.common.businessentities.VDS;
import org.ovirt.engine.core.common.businessentities.VmCheckpoint;
import org.ovirt.engine.core.common.businessentities.storage.DiskImage;
import org.ovirt.engine.core.common.businessentities.storage.Qcow2BitmapInfo;
import org.ovirt.engine.core.common.businessentities.storage.QemuImageInfo;
import org.ovirt.engine.core.compat.Guid;
import org.ovirt.engine.core.dao.DiskImageDao;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tells whether the qcow2 bitmaps backing a checkpoint's chain are still usable.
 * <p>
 * The engine tracks checkpoints in its database, but the bitmaps backing them live inside the qcow2 volumes, and the
 * two can drift apart - a bitmap can be missing, or be left {@code in-use} because the qemu that had it open died
 * before flushing it. Every operation that opens the image then fails: incremental backup, NBD export, disk resize.
 * <p>
 * Whether a bitmap is usable depends on whether a qemu process has the image open:
 * <ul>
 * <li><b>VM down</b> - the qcow2 header, read through {@code getQemuImageInfo}: {@code in-use} on an offline image
 * means the bitmap was never flushed.</li>
 * <li><b>VM up</b> - libvirt, through {@code checkpointCreateXML(REDEFINE | REDEFINE_VALIDATE)}: {@code in-use} is
 * also set for a healthy, actively recording bitmap, so only qemu's in-memory view can tell.</li>
 * </ul>
 */
@Singleton
public class VolumeBitmapsHelper {

    private static final Logger log = LoggerFactory.getLogger(VolumeBitmapsHelper.class);

    @Inject
    private ImagesHandler imagesHandler;
    @Inject
    private DiskImageDao diskImageDao;
    @Inject
    private VdsCommandsHelper vdsCommandsHelper;

    private Guid resolveHost(Guid storagePoolId) {
        return vdsCommandsHelper.getHostForExecution(storagePoolId, VDS::isQemuImageInfoBitmaps);
    }

    /**
     * Makes one disk of a down VM consistent with the checkpoints the engine knows: for every volume of the chain
     * the on-disk bitmaps are listed and compared against the engine's checkpoints. Orphan bitmaps (no checkpoint
     * owns them) and inconsistent checkpoint bitmaps are reported for removal; checkpoints that have no usable
     * bitmap left are returned so the caller can remove them from the database - the chain that is left behind is
     * fully usable for an incremental backup.
     * <p>
     * A checkpoint only has bitmaps on the disks its backup covered ({@code vm_checkpoint_disk_map}), so only the
     * checkpoints expected on <em>this</em> disk are judged by it.
     *
     * @param expectedOnDisk tells whether a checkpoint was created with a bitmap on this disk
     * @param removedBitmap callback invoked for every bitmap to remove from a volume, for auditing
     * @return the checkpoint ids to remove from the database, or {@code null} when the bitmaps could not be
     *         queried (nothing was touched in that case)
     */
    public Set<Guid> reconcileDisk(Guid storagePoolId,
            DiskImage leafImage,
            Set<VmCheckpoint> knownCheckpoints,
            Predicate<VmCheckpoint> expectedOnDisk,
            BiConsumer<DiskImage, String> removedBitmap) {
        if (!leafImage.isQcowFormat()) {
            return Collections.emptySet();
        }
        Guid host = resolveHost(storagePoolId);
        if (host == null) {
            return null;
        }

        // Map the checkpoints to the bitmap names they own, and scan every volume of the chain once.
        Set<String> checkpointBitmapNames = knownCheckpoints.stream()
                .map(checkpoint -> checkpoint.getId().toString())
                .collect(Collectors.toSet());
        Set<String> seenBitmapNames = new HashSet<>();
        Set<String> removedBitmapNames = new HashSet<>();

        for (DiskImage volume : getVolumeChain(leafImage)) {
            List<Qcow2BitmapInfo> bitmaps = getVolumeBitmaps(storagePoolId, volume, host, true);
            if (bitmaps == null) {
                return null;
            }
            for (Qcow2BitmapInfo bitmap : bitmaps) {
                seenBitmapNames.add(bitmap.getName());
                boolean ownedByCheckpoint = checkpointBitmapNames.contains(bitmap.getName());
                if (!ownedByCheckpoint || !bitmap.isValid()) {
                    // An orphan, or a checkpoint bitmap that was never flushed: both unusable, neither repairable.
                    if (!removedBitmapNames.contains(bitmap.getName())) {
                        log.warn("Removing {} bitmap '{}' from disk '{}' volume '{}'",
                                ownedByCheckpoint ? "inconsistent" : "orphan",
                                bitmap.getName(),
                                volume.getId(),
                                volume.getImageId());
                    }
                    removedBitmapNames.add(bitmap.getName());
                    if (removedBitmap != null) {
                        removedBitmap.accept(volume, bitmap.getName());
                    }
                }
            }
        }

        // A checkpoint whose bitmap is gone (removed above, or never created) can no longer be used:
        // remove it from the database. Only the checkpoints expected on this disk are judged by it.
        Set<Guid> removedCheckpoints = knownCheckpoints.stream()
                .filter(checkpoint -> removedBitmapNames.contains(checkpoint.getId().toString())
                        || expectedOnDisk.test(checkpoint)
                                && !seenBitmapNames.contains(checkpoint.getId().toString()))
                .map(VmCheckpoint::getId)
                .collect(Collectors.toSet());
        return removedCheckpoints;
    }

    /**
     * @return the bitmaps of a single volume, or {@code null} if they could not be queried
     */
    public List<Qcow2BitmapInfo> getVolumeBitmaps(Guid storagePoolId,
            DiskImage volume,
            Guid vdsId,
            boolean prepareAndTeardown) {
        QemuImageInfo imageInfo = imagesHandler.getQemuImageInfoFromVdsm(storagePoolId,
                volume.getStorageIds().get(0),
                volume.getId(),
                volume.getImageId(),
                vdsId,
                prepareAndTeardown);

        if (imageInfo == null) {
            // getQemuImageInfoFromVdsm swallows the error and returns null - report unknown rather than
            // destroying checkpoints on a transient error.
            log.warn("Failed to query the bitmaps of disk '{}' volume '{}'", volume.getId(), volume.getImageId());
            return null;
        }
        // Null bitmaps: the answer could not be parsed (e.g. the legacy vdsm array format). Never treat
        // that as "no bitmaps" - it would classify every checkpoint as broken.
        if (imageInfo.getBitmaps() == null) {
            log.warn("The bitmaps of disk '{}' volume '{}' could not be parsed, treating them as unknown",
                    volume.getId(), volume.getImageId());
            return null;
        }
        return imageInfo.getBitmaps();
    }

    private List<DiskImage> getVolumeChain(DiskImage leafImage) {
        List<DiskImage> chain = diskImageDao.getAllSnapshotsForLeaf(leafImage.getImageId())
                .stream()
                .filter(DiskImage::isQcowFormat)
                .collect(Collectors.toList());
        return chain.isEmpty() ? List.of(leafImage) : chain;
    }
}
