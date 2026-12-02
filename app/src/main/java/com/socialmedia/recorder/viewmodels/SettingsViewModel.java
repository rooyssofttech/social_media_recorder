package com.socialmedia.recorder.viewmodels;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;

import com.socialmedia.recorder.models.UserSettings;
import com.socialmedia.recorder.repositories.SettingsRepository;
import com.socialmedia.recorder.repositories.StreamingStateRepository;

/**
 * ViewModel for StreamingSettingsActivity and SettingsFragment.
 */
public class SettingsViewModel extends AndroidViewModel {
    private final SettingsRepository settingsRepository;
    private final StreamingStateRepository stateRepository;

    public SettingsViewModel(@NonNull Application application) {
        super(application);
        this.settingsRepository = SettingsRepository.getInstance(application);
        this.stateRepository = StreamingStateRepository.getInstance(application);
    }

    @NonNull
    public LiveData<UserSettings> getSettings() {
        return settingsRepository.getSettingsLiveData();
    }

    @NonNull
    public UserSettings getCurrentSettings() {
        return settingsRepository.getSettings();
    }

    public void saveSettings(@NonNull UserSettings settings) {
        settingsRepository.saveSettings(settings);
        if (!stateRepository.getCurrentTelemetry().getStatus().isStreamingOrStarting()) {
            stateRepository.updateTelemetry(stateRepository.getCurrentTelemetry().toBuilder()
                    .setResolutionLabel(settings.getResolutionLabel())
                    .setFps(settings.getFps())
                    .setInternalAudioStatusText(settings.isCaptureInternalAudio()
                            ? "Ready (Internal Only)"
                            : "Muted in Settings")
                    .build());
        }
    }
}
