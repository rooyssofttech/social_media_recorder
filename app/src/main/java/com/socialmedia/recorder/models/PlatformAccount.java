package com.socialmedia.recorder.models;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Non-secret metadata about a connected social media streaming destination.
 * OAuth tokens and stream keys are stored strictly in SecureCredentialManager (Android Keystore).
 */
public class PlatformAccount {
    private StreamingPlatform platform;
    private String accountId;
    private String displayName;
    private String accountType;
    private boolean connected;
    private boolean liveEligible;
    private String eligibilityNote;
    private long tokenExpiresAtMs;
    private String rtmpIngestUrl;

    public PlatformAccount(@NonNull StreamingPlatform platform) {
        this.platform = platform;
        this.accountId = "";
        this.displayName = "Not connected";
        this.accountType = "Unconfigured";
        this.connected = false;
        this.liveEligible = false;
        this.eligibilityNote = "";
        this.rtmpIngestUrl = "";
    }

    @NonNull
    public StreamingPlatform getPlatform() {
        return platform;
    }

    public void setPlatform(@NonNull StreamingPlatform platform) {
        this.platform = platform;
    }

    @NonNull
    public String getAccountId() {
        return accountId != null ? accountId : "";
    }

    public void setAccountId(@Nullable String accountId) {
        this.accountId = accountId;
    }

    @NonNull
    public String getDisplayName() {
        return displayName != null ? displayName : "Not connected";
    }

    public void setDisplayName(@Nullable String displayName) {
        this.displayName = displayName;
    }

    @NonNull
    public String getAccountType() {
        return accountType != null ? accountType : "";
    }

    public void setAccountType(@Nullable String accountType) {
        this.accountType = accountType;
    }

    public boolean isConnected() {
        return connected;
    }

    public void setConnected(boolean connected) {
        this.connected = connected;
    }

    public boolean isLiveEligible() {
        return liveEligible;
    }

    public void setLiveEligible(boolean liveEligible) {
        this.liveEligible = liveEligible;
    }

    @NonNull
    public String getEligibilityNote() {
        return eligibilityNote != null ? eligibilityNote : "";
    }

    public void setEligibilityNote(@Nullable String eligibilityNote) {
        this.eligibilityNote = eligibilityNote;
    }

    public long getTokenExpiresAtMs() {
        return tokenExpiresAtMs;
    }

    public void setTokenExpiresAtMs(long tokenExpiresAtMs) {
        this.tokenExpiresAtMs = tokenExpiresAtMs;
    }

    @NonNull
    public String getRtmpIngestUrl() {
        return rtmpIngestUrl != null ? rtmpIngestUrl : "";
    }

    public void setRtmpIngestUrl(@Nullable String rtmpIngestUrl) {
        this.rtmpIngestUrl = rtmpIngestUrl;
    }
}
