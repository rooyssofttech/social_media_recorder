package com.socialmedia.recorder.platforms;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.socialmedia.recorder.authentication.SecureCredentialManager;
import com.socialmedia.recorder.models.PlatformAccount;
import com.socialmedia.recorder.models.StreamingPlatform;
import com.socialmedia.recorder.repositories.SettingsRepository;

/**
 * Custom RTMP / RTMPS ingest server configuration manager.
 */
public class CustomRtmpManager {
    private final SettingsRepository settingsRepository;
    private final SecureCredentialManager credentialManager;

    public CustomRtmpManager(@NonNull Context context) {
        Context appContext = context.getApplicationContext();
        this.settingsRepository = SettingsRepository.getInstance(appContext);
        this.credentialManager = new SecureCredentialManager(appContext);
    }

    @NonNull
    public PlatformAccount getAccount() {
        PlatformAccount acct = settingsRepository.getPlatformAccount(StreamingPlatform.CUSTOM_RTMP);
        boolean hasUrl = isValidRtmpUrl(acct.getRtmpIngestUrl());
        boolean hasKey = credentialManager.hasStreamKey(StreamingPlatform.CUSTOM_RTMP);
        acct.setConnected(hasUrl && hasKey);
        acct.setLiveEligible(hasUrl && hasKey);
        if (hasUrl && acct.getDisplayName().equals("Not connected")) {
            acct.setDisplayName("Custom RTMP Ingest");
            acct.setAccountType("RTMP / RTMPS");
        }
        return acct;
    }

    public boolean isValidRtmpUrl(@Nullable String url) {
        if (url == null) return false;
        String trimmed = url.trim().toLowerCase();
        return (trimmed.startsWith("rtmp://") || trimmed.startsWith("rtmps://")) && trimmed.length() > 10;
    }

    public boolean saveCustomEndpoint(@NonNull String label, @NonNull String rtmpUrl, @NonNull String streamKey) {
        if (!isValidRtmpUrl(rtmpUrl) || streamKey.trim().isEmpty()) {
            return false;
        }
        credentialManager.saveStreamKey(StreamingPlatform.CUSTOM_RTMP, streamKey.trim());
        PlatformAccount acct = new PlatformAccount(StreamingPlatform.CUSTOM_RTMP);
        acct.setDisplayName(label.trim().isEmpty() ? "Custom RTMP Server" : label.trim());
        acct.setAccountType(rtmpUrl.trim().toLowerCase().startsWith("rtmps://") ? "RTMPS (TLS)" : "RTMP");
        acct.setConnected(true);
        acct.setLiveEligible(true);
        acct.setRtmpIngestUrl(rtmpUrl.trim());
        acct.setEligibilityNote("Custom ingest server validated & stream key encrypted via Android Keystore.");
        settingsRepository.savePlatformAccount(acct);
        return true;
    }

    @Nullable
    public String getDecryptedStreamKey() {
        return credentialManager.getStreamKey(StreamingPlatform.CUSTOM_RTMP);
    }

    public void disconnect() {
        credentialManager.clearPlatformCredentials(StreamingPlatform.CUSTOM_RTMP);
        settingsRepository.clearPlatformAccount(StreamingPlatform.CUSTOM_RTMP);
    }
}
