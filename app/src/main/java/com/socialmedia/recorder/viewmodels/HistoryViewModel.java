package com.socialmedia.recorder.viewmodels;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.socialmedia.recorder.database.StreamingHistoryRepository;
import com.socialmedia.recorder.models.StreamingSession;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * ViewModel for StreamingHistoryActivity (metadata-only SQLite session log).
 */
public class HistoryViewModel extends AndroidViewModel {
    private final StreamingHistoryRepository historyRepository;
    private final MutableLiveData<List<StreamingSession>> sessionsLiveData = new MutableLiveData<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    public HistoryViewModel(@NonNull Application application) {
        super(application);
        this.historyRepository = new StreamingHistoryRepository(application);
        loadSessions();
    }

    @NonNull
    public LiveData<List<StreamingSession>> getSessions() {
        return sessionsLiveData;
    }

    public void loadSessions() {
        executor.execute(() -> sessionsLiveData.postValue(historyRepository.getAllSessions()));
    }

    public void clearHistory() {
        executor.execute(() -> {
            historyRepository.clearAllHistory();
            sessionsLiveData.postValue(historyRepository.getAllSessions());
        });
    }
}
