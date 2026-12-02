package com.socialmedia.recorder.repositories;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.socialmedia.recorder.models.StreamingTelemetry;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Reactive state bus connecting Services, Managers, Floating Overlay, and MVVM UI ViewModels.
 */
public class StreamingStateRepository {
    private static final int MAX_EVENTS = 60;
    private static volatile StreamingStateRepository instance;

    private final MutableLiveData<StreamingTelemetry> telemetryLiveData = new MutableLiveData<>();
    private final MutableLiveData<List<String>> eventLogLiveData = new MutableLiveData<>(Collections.emptyList());
    private final List<String> eventRing = new ArrayList<>();
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss", Locale.US);

    private StreamingStateRepository(@NonNull Context context) {
        SettingsRepository settingsRepo = SettingsRepository.getInstance(context);
        telemetryLiveData.setValue(StreamingTelemetry.initial(settingsRepo.getSettings()));
        appendEvent("Social Media Recorder initialized (Stream-Only, No Local Recording).");
    }

    @NonNull
    public static StreamingStateRepository getInstance(@NonNull Context context) {
        if (instance == null) {
            synchronized (StreamingStateRepository.class) {
                if (instance == null) {
                    instance = new StreamingStateRepository(context);
                }
            }
        }
        return instance;
    }

    @NonNull
    public LiveData<StreamingTelemetry> getTelemetryLiveData() {
        return telemetryLiveData;
    }

    @NonNull
    public StreamingTelemetry getCurrentTelemetry() {
        StreamingTelemetry value = telemetryLiveData.getValue();
        if (value == null) {
            return new StreamingTelemetry.Builder().build();
        }
        return value;
    }

    public void updateTelemetry(@NonNull StreamingTelemetry updated) {
        telemetryLiveData.postValue(updated);
    }

    @NonNull
    public LiveData<List<String>> getEventLogLiveData() {
        return eventLogLiveData;
    }

    public synchronized void appendEvent(@NonNull String message) {
        String stamped = "[" + timeFormat.format(new Date()) + "] " + message;
        eventRing.add(0, stamped);
        if (eventRing.size() > MAX_EVENTS) {
            eventRing.remove(eventRing.size() - 1);
        }
        eventLogLiveData.postValue(new ArrayList<>(eventRing));
    }
}
