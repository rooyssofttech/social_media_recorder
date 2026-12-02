package com.socialmedia.recorder.viewmodels;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;

import com.socialmedia.recorder.models.StreamingTelemetry;
import com.socialmedia.recorder.repositories.StreamingStateRepository;

import java.util.List;

/**
 * ViewModel for StreamingStatusActivity showing real-time encoder telemetry and session event log.
 */
public class StatusViewModel extends AndroidViewModel {
    private final StreamingStateRepository stateRepository;

    public StatusViewModel(@NonNull Application application) {
        super(application);
        this.stateRepository = StreamingStateRepository.getInstance(application);
    }

    @NonNull
    public LiveData<StreamingTelemetry> getTelemetry() {
        return stateRepository.getTelemetryLiveData();
    }

    @NonNull
    public LiveData<List<String>> getEventLog() {
        return stateRepository.getEventLogLiveData();
    }
}
