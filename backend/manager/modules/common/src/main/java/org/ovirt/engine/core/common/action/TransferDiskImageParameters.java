package org.ovirt.engine.core.common.action;

import org.ovirt.engine.core.common.AuditLogType;
import org.ovirt.engine.core.common.businessentities.storage.TimeoutPolicyType;
import org.ovirt.engine.core.common.businessentities.storage.TransferClientType;
import org.ovirt.engine.core.common.businessentities.storage.TransferType;
import org.ovirt.engine.core.common.businessentities.storage.VolumeFormat;
import org.ovirt.engine.core.compat.Guid;

public class TransferDiskImageParameters extends ImagesActionsParametersBase {
    private static final long serialVersionUID = 7834167203208979364L;

    // Members used to persist data during command execution
    long sessionExpiration;
    AuditLogType auditLogType;
    long lastPauseLogTime;
    String downloadFilename;
    boolean retryExtendTicket = true;
    private long transferSize;
    private TransferType transferType = TransferType.Upload;
    private AddDiskParameters addDiskParameters;
    private Integer clientInactivityTimeout;
    private TimeoutPolicyType timeoutPolicyType;
    private VolumeFormat volumeFormat;
    private VolumeFormat sourceVolumeFormat;
    private Guid backupId;
    private TransferClientType transferClientType = TransferClientType.UNKNOWN;

    // Transfer only specified image data instead of entire image chain.
    private boolean shallow;

    // Managed block storage upload conversion: the uploaded volume and the volume it is converted into.
    private Guid uploadVolumeId;
    private Guid convertedVolumeId;
    // Progress of the conversion cleanup, so that a failed step can be retried on the next poll.
    private boolean conversionFailed;
    private boolean uploadVolumeRemoved;
    private int conversionCleanupAttempts;

    public TransferDiskImageParameters() { }

    public TransferDiskImageParameters(Guid storageDomainId, AddDiskParameters addDiskParameters) {
        setStorageDomainId(storageDomainId);
        this.addDiskParameters = addDiskParameters;
    }

    public AddDiskParameters getAddDiskParameters() {
        return addDiskParameters;
    }

    public void setAddDiskParameters(AddDiskParameters addDiskParameters) {
        this.addDiskParameters = addDiskParameters;
    }

    public long getTransferSize() {
        return transferSize;
    }

    public void setTransferSize(long transferSize) {
        this.transferSize = transferSize;
    }

    public long getSessionExpiration() {
        return sessionExpiration;
    }

    public void setSessionExpiration(long sessionExpiration) {
        this.sessionExpiration = sessionExpiration;
    }

    public AuditLogType getAuditLogType() {
        return auditLogType;
    }

    public void setAuditLogType(AuditLogType auditLogType) {
        this.auditLogType = auditLogType;
    }

    public long getLastPauseLogTime() {
        return lastPauseLogTime;
    }

    public void setLastPauseLogTime(long lastPauseLogTime) {
        this.lastPauseLogTime = lastPauseLogTime;
    }

    public TransferType getTransferType() {
        return transferType;
    }

    public void setTransferType(TransferType transferType) {
        this.transferType = transferType;
    }

    public String getDownloadFilename() {
        return downloadFilename;
    }

    public void setDownloadFilename(String downloadFilename) {
        this.downloadFilename = downloadFilename;
    }

    public boolean isRetryExtendTicket() {
        return retryExtendTicket;
    }

    public void setRetryExtendTicket(boolean retryExtendTicket) {
        this.retryExtendTicket = retryExtendTicket;
    }

    public Integer getClientInactivityTimeout() {
        return clientInactivityTimeout;
    }

    public void setClientInactivityTimeout(Integer clientInactivityTimeout) {
        this.clientInactivityTimeout = clientInactivityTimeout;
    }

    public TimeoutPolicyType getTimeoutPolicyType() {
        return timeoutPolicyType;
    }

    public void setTimeoutPolicyType(TimeoutPolicyType timeoutPolicy) {
        this.timeoutPolicyType = timeoutPolicy;
    }

    public VolumeFormat getVolumeFormat() {
        return volumeFormat;
    }

    public void setVolumeFormat(VolumeFormat volumeFormat) {
        this.volumeFormat = volumeFormat;
    }

    public VolumeFormat getSourceVolumeFormat() {
        return sourceVolumeFormat;
    }

    public void setSourceVolumeFormat(VolumeFormat sourceVolumeFormat) {
        this.sourceVolumeFormat = sourceVolumeFormat;
    }

    public Guid getBackupId() {
        return backupId;
    }

    public void setBackupId(Guid backupId) {
        this.backupId = backupId;
    }

    public TransferClientType getTransferClientType() {
        return transferClientType;
    }

    public void setTransferClientType(TransferClientType transferClientType) {
        this.transferClientType = transferClientType;
    }

    public boolean isShallow() {
        return shallow;
    }

    public void setShallow(boolean shallow) {
        this.shallow = shallow;
    }

    public Guid getUploadVolumeId() {
        return uploadVolumeId;
    }

    public void setUploadVolumeId(Guid uploadVolumeId) {
        this.uploadVolumeId = uploadVolumeId;
    }

    public Guid getConvertedVolumeId() {
        return convertedVolumeId;
    }

    public void setConvertedVolumeId(Guid convertedVolumeId) {
        this.convertedVolumeId = convertedVolumeId;
    }

    public boolean isConversionFailed() {
        return conversionFailed;
    }

    public void setConversionFailed(boolean conversionFailed) {
        this.conversionFailed = conversionFailed;
    }

    public boolean isUploadVolumeRemoved() {
        return uploadVolumeRemoved;
    }

    public void setUploadVolumeRemoved(boolean uploadVolumeRemoved) {
        this.uploadVolumeRemoved = uploadVolumeRemoved;
    }

    public int getConversionCleanupAttempts() {
        return conversionCleanupAttempts;
    }

    public void setConversionCleanupAttempts(int conversionCleanupAttempts) {
        this.conversionCleanupAttempts = conversionCleanupAttempts;
    }
}
