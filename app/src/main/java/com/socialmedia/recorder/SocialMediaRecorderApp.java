package com.socialmedia.recorder;

import android.app.Application;

import com.socialmedia.recorder.repositories.SettingsRepository;
import com.socialmedia.recorder.repositories.StreamingStateRepository;
import com.socialmedia.recorder.utils.NotificationHelper;

/**
 * Application entry initializing notification channels and singleton state repositories.
 */
public class SocialMediaRecorderApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        NotificationHelper.ensureChannels(this);
        SettingsRepository.getInstance(this);
        StreamingStateRepository.getInstance(this);
    }
}
