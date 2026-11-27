package org.ovirt.engine.ui.uicommonweb.models.storage;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import org.ovirt.engine.core.common.action.ActionParametersBase;
import org.ovirt.engine.core.common.action.ActionType;
import org.ovirt.engine.core.common.businessentities.storage.DiskImage;
import org.ovirt.engine.ui.frontend.Frontend;
import org.ovirt.engine.ui.uicommonweb.Linq;
import org.ovirt.engine.ui.uicompat.IFrontendMultipleActionAsyncCallback;

public class DownloadImageManager {

    private static final Logger log = Logger.getLogger(DownloadImageManager.class.getName());

    private static DownloadImageManager instance;

    public static DownloadImageManager getInstance() {
        if (instance == null) {
            instance = new DownloadImageManager();
        }
        return instance;
    }

    public void startDownload(List<DiskImage> disks) {
        log.info("Start download for disks: " + Linq.getDiskAliases(disks)); //$NON-NLS-1$

        // Managed block storage disks are transferred by a different command, so a mixed
        // selection is split into one batch per command.
        Map<ActionType, List<ActionParametersBase>> parametersByActionType = new LinkedHashMap<>();
        for (DiskImage disk : disks) {
            parametersByActionType.computeIfAbsent(Linq.transferDiskImageActionType(disk), k -> new ArrayList<>())
                    .add(DownloadImageHandler.createInitParams(disk));
        }

        parametersByActionType.forEach((actionType, transferDiskImageParameters) ->
                Frontend.getInstance().runMultipleAction(actionType, transferDiskImageParameters,
                        getDownloadCallback(), true, true));
    }

    private IFrontendMultipleActionAsyncCallback getDownloadCallback() {
        return result -> result.getReturnValue()
                .forEach(actionReturnValue -> {
                    if (actionReturnValue.getSucceeded()) {
                        new DownloadImageHandler(actionReturnValue.getActionReturnValue()).start();
                    }
                });
    }
}
