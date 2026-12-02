package com.socialmedia.recorder.viewmodels;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;

import com.socialmedia.recorder.models.PlatformAccount;
import com.socialmedia.recorder.models.StreamingPlatform;
import com.socialmedia.recorder.models.StreamingTelemetry;
import com.socialmedia.recorder.models.UserSettings;
import com.socialmedia.recorder.platforms.CustomRtmpManager;
import com.socialmedia.recorder.platforms.FacebookLiveManager;
import com.socialmedia.recorder.platforms.InstagramLiveManager;
import com.socialmedia.recorder.repositories.SettingsRepository;
import com.socialmedia.recorder.repositories.StreamingStateRepository;

/**
 * ViewModel powering DashboardFragment and DashboardActivity telemetry cards.
 */
public class DashboardViewModel extends AndroidViewModel {
    private final SettingsRepository settingsRepository;
    private final StreamingStateRepository stateRepository;
    private final FacebookLiveManager facebookLiveManager;
    private final InstagramLiveManager instagramLiveManager;
    private final CustomRtmpManager customRtmpManager;

    public DashboardViewModel(@NonNull Application application) {
        super(application);
        this.settingsRepository = SettingsRepository.getInstance(application);
        this.stateRepository = StreamingStateRepository.getInstance(application);
        this.facebookLiveManager = new FacebookLiveManager(application);
        this.instagramLiveManager = new InstagramLiveManager(application);
        this.customRtmpManager = new CustomRtmpManager(application);
    }

    @NonNull
    public LiveData<StreamingTelemetry> getTelemetry() {
        return stateRepository.getTelemetryLiveData();
    }

    @NonNull
    public LiveData<UserSettings> getSettings() {
        return settingsRepository.getSettingsLiveData();
    }

    @NonNull
    public PlatformAccount getSelectedPlatformAccount() {
        StreamingPlatform selected = settingsRepository.getSettings().getSelectedPlatform();
        switch (selected) {
            case FACEBOOK_LIVE:
                return facebookLiveManager.getAccount();
            case INSTAGRAM_LIVE:
                return instagramLiveManager.getAccount();
            case CUSTOM_RTMP:
            default:
                return customRtmpManager.getAccount();
        }
    }

    public boolean isSelectedDestinationReady() {
        StreamingPlatform selected = settingsRepository.getSettings().getSelectedPlatform();
        PlatformAccount acct = getSelectedPlatformAccount();
        if (selected == StreamingPlatform.FACEBOOK_LIVE) {
            String key = facebookLiveManager.getDecryptedStreamKey();
            return (key != null && !key.isEmpty()) || acct.isConnected();
        } else if (selected == StreamingPlatform.INSTAGRAM_LIVE) {
            String key = instagramLiveManager.getDecryptedStreamKey();
            return key != null && !key.isEmpty() && !acct.getRtmpIngestUrl().isEmpty();
        } else {
            String key = customRtmpManager.getDecryptedStreamKey();
            return key != null && !key.isEmpty() && customRtmpManager.isValidRtmpUrl(acct.getRtmpIngestUrl());
        }
    }

    public void setWaitingForPermission(boolean waiting) {
        StreamingTelemetry current = stateRepository.getCurrentTelemetry();
        if (waiting && !current.getStatus().isStreamingOrStarting()) {
            stateRepository.updateTelemetry(current.toBuilder()
                    .setStatus(com.socialmedia.recorder.streaming.StreamingStatus.WAITING_FOR_PERMISSION)
                    .setErrorMessage(null)
                    .setLastEventMessage("Waiting for MediaProjection screen capture consent...")
                    .build());
        } else if (!waiting && current.getStatus() == com.socialmedia.recorder.streaming.StreamingStatus.WAITING_FOR_PERMISSION) {
            stateRepository.updateTelemetry(current.toBuilder()
                    .setStatus(com.socialmedia.recorder.streaming.StreamingStatus.IDLE)
                    .setLastEventMessage("Screen capture consent cancelled.")
                    .build());
        }
    }
}
