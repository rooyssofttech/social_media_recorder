package com.socialmedia.recorder.viewmodels;

import android.app.Application;
import android.content.Context;
import android.content.Intent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.socialmedia.recorder.authentication.OAuthManager;
import com.socialmedia.recorder.models.PlatformAccount;
import com.socialmedia.recorder.models.StreamingPlatform;
import com.socialmedia.recorder.models.UserSettings;
import com.socialmedia.recorder.platforms.CustomRtmpManager;
import com.socialmedia.recorder.platforms.FacebookLiveManager;
import com.socialmedia.recorder.platforms.InstagramLiveManager;
import com.socialmedia.recorder.repositories.SettingsRepository;
import com.socialmedia.recorder.repositories.StreamingStateRepository;

/**
 * ViewModel for PlatformSelectionActivity and PlatformFragment (Facebook Live, Instagram Live, Custom RTMP).
 */
public class PlatformViewModel extends AndroidViewModel {
    private final SettingsRepository settingsRepository;
    private final StreamingStateRepository stateRepository;
    private final FacebookLiveManager facebookLiveManager;
    private final InstagramLiveManager instagramLiveManager;
    private final CustomRtmpManager customRtmpManager;
    private final OAuthManager oAuthManager;

    private final MutableLiveData<String> feedbackMessage = new MutableLiveData<>();
    private final MutableLiveData<PlatformAccount> activeAccountLive = new MutableLiveData<>();

    public PlatformViewModel(@NonNull Application application) {
        super(application);
        this.settingsRepository = SettingsRepository.getInstance(application);
        this.stateRepository = StreamingStateRepository.getInstance(application);
        this.facebookLiveManager = new FacebookLiveManager(application);
        this.instagramLiveManager = new InstagramLiveManager(application);
        this.customRtmpManager = new CustomRtmpManager(application);
        this.oAuthManager = new OAuthManager(application);
        refreshActiveAccount();
    }

    @NonNull
    public LiveData<UserSettings> getSettings() {
        return settingsRepository.getSettingsLiveData();
    }

    @NonNull
    public LiveData<PlatformAccount> getActiveAccount() {
        return activeAccountLive;
    }

    @NonNull
    public LiveData<String> getFeedbackMessage() {
        return feedbackMessage;
    }

    public void selectPlatform(@NonNull StreamingPlatform platform) {
        settingsRepository.setSelectedPlatform(platform);
        stateRepository.updateTelemetry(stateRepository.getCurrentTelemetry().toBuilder()
                .setPlatform(platform)
                .build());
        stateRepository.appendEvent("Selected platform: " + platform.getDisplayName());
        refreshActiveAccount();
    }

    public void refreshActiveAccount() {
        StreamingPlatform selected = settingsRepository.getSettings().getSelectedPlatform();
        if (selected == StreamingPlatform.FACEBOOK_LIVE) {
            activeAccountLive.postValue(facebookLiveManager.getAccount());
        } else if (selected == StreamingPlatform.INSTAGRAM_LIVE) {
            activeAccountLive.postValue(instagramLiveManager.getAccount());
        } else {
            activeAccountLive.postValue(customRtmpManager.getAccount());
        }
    }

    public void saveFacebookAppId(@NonNull String appId) {
        UserSettings s = settingsRepository.getSettings();
        s.setFacebookAppId(appId.trim());
        settingsRepository.saveSettings(s);
    }

    public void saveInstagramAppId(@NonNull String appId) {
        UserSettings s = settingsRepository.getSettings();
        s.setInstagramAppId(appId.trim());
        settingsRepository.saveSettings(s);
    }

    public void launchOAuth(@NonNull Context activityContext, @NonNull StreamingPlatform platform) {
        UserSettings s = settingsRepository.getSettings();
        boolean launched;
        if (platform == StreamingPlatform.FACEBOOK_LIVE) {
            if (s.getFacebookAppId().isEmpty()) {
                feedbackMessage.postValue("Enter your registered Meta App ID first, or configure Facebook Live Producer RTMPS URL & Stream Key below.");
                return;
            }
            launched = facebookLiveManager.startOfficialOAuth(activityContext, s.getFacebookAppId());
        } else {
            if (s.getInstagramAppId().isEmpty()) {
                feedbackMessage.postValue("Enter your registered Meta/Instagram App ID first, or configure Instagram Live Producer RTMPS URL & Stream Key below.");
                return;
            }
            launched = instagramLiveManager.startOfficialOAuth(activityContext, s.getInstagramAppId());
        }
        if (!launched) {
            feedbackMessage.postValue("No browser found to open official Meta OAuth dialog.");
        }
    }

    public void handleOAuthRedirect(@Nullable Intent intent) {
        oAuthManager.handleRedirectIntent(intent, new OAuthManager.OAuthCallbackListener() {
            @Override
            public void onOAuthSuccess(@NonNull StreamingPlatform platform, @Nullable String codeOrToken) {
                if (platform == StreamingPlatform.FACEBOOK_LIVE) {
                    facebookLiveManager.verifyConnectedAccount(new FacebookLiveManager.Callback() {
                        @Override
                        public void onSuccess(@NonNull PlatformAccount account) {
                            feedbackMessage.postValue("Connected to Facebook: " + account.getDisplayName());
                            refreshActiveAccount();
                        }

                        @Override
                        public void onError(@NonNull String message) {
                            feedbackMessage.postValue(message);
                            refreshActiveAccount();
                        }
                    });
                } else if (platform == StreamingPlatform.INSTAGRAM_LIVE) {
                    instagramLiveManager.verifyProfessionalAccount(new InstagramLiveManager.Callback() {
                        @Override
                        public void onSuccess(@NonNull PlatformAccount account) {
                            feedbackMessage.postValue("Connected to Instagram: " + account.getDisplayName());
                            refreshActiveAccount();
                        }

                        @Override
                        public void onError(@NonNull String message) {
                            feedbackMessage.postValue(message);
                            refreshActiveAccount();
                        }
                    });
                }
            }

            @Override
            public void onOAuthError(@NonNull String message) {
                feedbackMessage.postValue(message);
            }
        });
    }

    public void saveIngestCredentials(
            @NonNull StreamingPlatform platform,
            @NonNull String label,
            @NonNull String rtmpUrl,
            @NonNull String streamKey) {
        if (streamKey.trim().isEmpty()) {
            feedbackMessage.postValue("Stream key cannot be empty.");
            return;
        }
        if (platform == StreamingPlatform.FACEBOOK_LIVE) {
            facebookLiveManager.saveLiveProducerCredentials(label, rtmpUrl, streamKey);
            feedbackMessage.postValue("Facebook Live Producer RTMPS credentials encrypted & saved.");
        } else if (platform == StreamingPlatform.INSTAGRAM_LIVE) {
            instagramLiveManager.saveLiveProducerCredentials(label, rtmpUrl, streamKey);
            feedbackMessage.postValue("Instagram Live Producer RTMPS credentials encrypted & saved.");
        } else {
            boolean ok = customRtmpManager.saveCustomEndpoint(label, rtmpUrl, streamKey);
            feedbackMessage.postValue(ok
                    ? "Custom RTMP endpoint encrypted & saved."
                    : "Invalid RTMP/RTMPS URL. Must start with rtmp:// or rtmps://.");
        }
        refreshActiveAccount();
    }

    public void disconnectSelectedPlatform() {
        StreamingPlatform selected = settingsRepository.getSettings().getSelectedPlatform();
        if (selected == StreamingPlatform.FACEBOOK_LIVE) {
            facebookLiveManager.disconnect();
        } else if (selected == StreamingPlatform.INSTAGRAM_LIVE) {
            instagramLiveManager.disconnect();
        } else {
            customRtmpManager.disconnect();
        }
        feedbackMessage.postValue(selected.getDisplayName() + " disconnected and Keystore credentials cleared.");
        refreshActiveAccount();
    }
}
