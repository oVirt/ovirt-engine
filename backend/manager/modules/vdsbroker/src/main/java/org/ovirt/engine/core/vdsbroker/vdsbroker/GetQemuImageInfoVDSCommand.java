package org.ovirt.engine.core.vdsbroker.vdsbroker;

import java.util.List;
import java.util.Map;

import org.ovirt.engine.core.common.businessentities.storage.Qcow2BitmapInfo;
import org.ovirt.engine.core.common.businessentities.storage.QcowCompat;
import org.ovirt.engine.core.common.businessentities.storage.QemuImageInfo;
import org.ovirt.engine.core.common.businessentities.storage.QemuVolumeFormat;
import org.ovirt.engine.core.common.utils.EnumUtils;
import org.ovirt.engine.core.common.vdscommands.GetVolumeInfoVDSCommandParameters;

public class GetQemuImageInfoVDSCommand<P extends GetVolumeInfoVDSCommandParameters> extends VdsBrokerCommand<P> {
    private QemuImageInfoReturn result;

    public GetQemuImageInfoVDSCommand(P parameters) {
        super(parameters);
    }

    @Override
    protected void executeVdsBrokerCommand() {
        GetVolumeInfoVDSCommandParameters params = getParameters();
        result = getBroker().getQemuImageInfo(
                params.getStorageDomainId().toString(),
                params.getStoragePoolId().toString(),
                params.getImageGroupId().toString(),
                params.getImageId().toString());
        proceedProxyReturnValue();
        setReturnValue(buildImageEntity(result.getQemuImageInfo()));
        getVDSReturnValue().setSucceeded(getReturnValue() != null);
    }

    @Override
    protected Status getReturnStatus() {
        return result.getStatus();
    }

    @Override
    protected Object getReturnValueFromBroker() {
        return result;
    }

    public QemuImageInfo buildImageEntity(Map<String, Object> struct) {
        QemuImageInfo qemuImageInfo = new QemuImageInfo();
        try {
            qemuImageInfo.setImageId(getParameters().getImageId());
            qemuImageInfo.setImageGroupId(getParameters().getImageGroupId());
            qemuImageInfo.setStorageDomainId(getParameters().getStorageDomainId());
            qemuImageInfo.setStoragePoolId(getParameters().getStoragePoolId());
            if (struct.containsKey("compat")) {
                qemuImageInfo.setQcowCompat(QcowCompat.forCompatValue(struct.get("compat").toString()));
            }
            if (struct.containsKey("format")) {
                qemuImageInfo.setQemuVolumeFormat(EnumUtils.valueOf(QemuVolumeFormat.class, struct.get("format")
                        .toString(), true));
            }
            if (struct.containsKey("backingfile")) {
                qemuImageInfo.setBackingFile(struct.get("backingfile").toString());
            }
            if (struct.containsKey("virtualsize")) {
                qemuImageInfo.setSize(Long.parseLong(struct.get("virtualsize").toString()));
            }
            if (struct.containsKey("clustersize")) {
                qemuImageInfo.setClusterSize(Long.parseLong(struct.get("clustersize").toString()));
            }
            if (struct.containsKey("bitmaps") && struct.get("bitmaps") != null) {
                Object[] bitmaps = (Object[]) struct.get("bitmaps");
                List<Qcow2BitmapInfo> parsedBitmaps = VdsBrokerObjectsBuilder.buildQcow2Bitmaps(bitmaps);
                if (parsedBitmaps != null) {
                    qemuImageInfo.setBitmaps(parsedBitmaps);
                }
                // Parsing failed - leave the bitmaps null (unknown), the consumers that act on
                // them (checkpoint reconciliation) must not mistake that for "no bitmaps".
                // The rest of the image info stays valid.
            }
            if (!struct.containsKey("bitmaps") && getVds().isQemuImageInfoBitmaps()) {
                // A capable host always reports the bitmaps of a qcow2 volume - also when there
                // are none. A missing key on such a host therefore means "no bitmaps", not
                // "unknown" - otherwise a checkpoint whose bitmap was never created could not
                // be detected when no other bitmap is on the volume.
                qemuImageInfo.setBitmaps(List.of());
            }
        } catch (RuntimeException ex) {
            log.error("Failed building Qemu image: {}", ex.getMessage());
            printReturnValue();
            log.debug("Exception", ex);
            qemuImageInfo = null;
        }
        return qemuImageInfo;
    }

}
