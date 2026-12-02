package com.socialmedia.recorder.streaming;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.socialmedia.recorder.database.StreamingHistoryRepository;
import com.socialmedia.recorder.encoder.MediaEncoderManager;
import com.socialmedia.recorder.models.StreamingSession;
import com.socialmedia.recorder.models.StreamingTelemetry;
import com.socialmedia.recorder.repositories.StreamingStateRepository;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Core real-time live streaming coordinator:
 * - Bridges MediaEncoderManager (H.264 + AAC) into StreamingTransport (RTMP/RTMPS)
 * - Emits verified StreamingStatus states (LIVE only after server publish confirmation)
 * - Tracks duration, bitrate, dropped frames, reconnect attempts, and lightweight SQLite history
 */
public class LiveStreamingManager implements MediaEncoderManager.EncodedMediaSink {
    private static final int MAX_RECONNECT_ATTEMPTS = 5;

    private final Context appContext;
    private final StreamingStateRepository stateRepository;
    private final StreamingHistoryRepository historyRepository;
    private final StreamingTransport transport;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Nullable
    private StreamingConfig currentConfig;
    @Nullable
    private ScheduledFuture<?> durationTicker;
    @Nullable
    private Runnable onFatalStopCallback;

    private volatile boolean sessionActive = false;
    private volatile boolean stopping = false;
    private volatile boolean paused = false;
    private long liveStartTimeMs = 0L;
    private long sessionInitTimeMs = 0L;
    private int reconnectAttempts = 0;
    private int bitrateSumKbps = 0;
    private int bitrateSamples = 0;

    public LiveStreamingManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.stateRepository = StreamingStateRepository.getInstance(appContext);
        this.historyRepository = new StreamingHistoryRepository(appContext);
        this.transport = new RtmpStreamingTransport();
    }

    public synchronized void startStreaming(
            @NonNull StreamingConfig config,
            @Nullable Runnable onFatalStopCallback) {
        stopStreamingInternal(StreamingStatus.IDLE, null, false);
        this.currentConfig = config;
        this.onFatalStopCallback = onFatalStopCallback;
        this.sessionActive = true;
        this.stopping = false;
        this.paused = false;
        this.sessionInitTimeMs = System.currentTimeMillis();
        this.liveStartTimeMs = 0L;
        this.reconnectAttempts = 0;
        this.bitrateSumKbps = 0;
        this.bitrateSamples = 0;

        connectTransport(config);
    }

    private void connectTransport(@NonNull StreamingConfig config) {
        updateStatus(StreamingStatus.CONNECTING, null,
                "Connecting to " + config.getPlatform().getDisplayName() + "...");

        transport.connect(config, new StreamingTransport.Listener() {
            @Override
            public void onConnecting(@NonNull String endpointSummary) {
                stateRepository.appendEvent("Connecting to endpoint: " + endpointSummary);
            }

            @Override
            public void onStartingStream() {
                updateStatus(StreamingStatus.STARTING_STREAM, null,
                        "Handshaking & negotiating publish stream...");
                stateRepository.appendEvent("Negotiating RTMP publish stream...");
            }

            @Override
            public void onLiveConfirmed() {
                reconnectAttempts = 0;
                if (liveStartTimeMs == 0L) {
                    liveStartTimeMs = System.currentTimeMillis();
                }
                startDurationTicker();
                updateStatus(StreamingStatus.LIVE, null, "Live broadcast confirmed by server.");
                stateRepository.appendEvent("LIVE: Server confirmed NetStream.Publish.Start.");
            }

            @Override
            public void onUploadMetrics(int uploadBitrateKbps, long droppedFrames, long videoSent, long audioSent) {
                if (uploadBitrateKbps > 0) {
                    bitrateSumKbps += uploadBitrateKbps;
                    bitrateSamples++;
                }
                long durationSec = liveStartTimeMs > 0L
                        ? Math.max(0L, (System.currentTimeMillis() - liveStartTimeMs) / 1000L)
                        : 0L;
                StreamingTelemetry updated = stateRepository.getCurrentTelemetry().toBuilder()
                        .setUploadBitrateKbps(uploadBitrateKbps)
                        .setDroppedFrames(droppedFrames)
                        .setVideoFramesSent(videoSent)
                        .setAudioFramesSent(audioSent)
                        .setDurationSeconds(durationSec)
                        .build();
                stateRepository.updateTelemetry(updated);
            }

            @Override
            public void onTransportDisconnected(@NonNull String reason, boolean recoverable) {
                handleDisconnectOrError(reason, recoverable);
            }

            @Override
            public void onTransportError(@NonNull String errorMessage, boolean recoverable) {
                handleDisconnectOrError(errorMessage, recoverable);
            }
        });
    }

    private void handleDisconnectOrError(@NonNull String message, boolean recoverable) {
        if (!sessionActive || stopping || currentConfig == null) {
            return;
        }
        if (recoverable && currentConfig.isAutoReconnect() && reconnectAttempts < MAX_RECONNECT_ATTEMPTS) {
            reconnectAttempts++;
            int delay = Math.max(2, currentConfig.getReconnectDelaySec());
            updateStatus(StreamingStatus.RECONNECTING, message,
                    "Connection lost. Reconnecting (" + reconnectAttempts + "/" + MAX_RECONNECT_ATTEMPTS + ")...");
            stateRepository.appendEvent("Reconnecting attempt " + reconnectAttempts + ": " + message);
            scheduler.schedule(() -> {
                if (sessionActive && !stopping && currentConfig != null) {
                    connectTransport(currentConfig);
                }
            }, delay, TimeUnit.SECONDS);
        } else {
            stateRepository.appendEvent("Stream failed: " + message);
            stopStreamingInternal(StreamingStatus.FAILED, message, true);
            if (onFatalStopCallback != null) {
                mainHandler.post(onFatalStopCallback);
            }
        }
    }

    public synchronized void stopStreaming() {
        stopStreamingInternal(StreamingStatus.STOPPED, null, true);
    }

    private synchronized void stopStreamingInternal(
            @NonNull StreamingStatus terminalStatus,
            @Nullable String errorMessage,
            boolean recordHistory) {
        if (!sessionActive && terminalStatus != StreamingStatus.IDLE) {
            updateStatus(terminalStatus, errorMessage, terminalStatus.getLabel());
            return;
        }
        stopping = true;
        boolean hadConfig = currentConfig != null;
        if (hadConfig && terminalStatus != StreamingStatus.IDLE) {
            updateStatus(StreamingStatus.STOPPING, errorMessage, "Stopping live broadcast...");
        }
        stopDurationTicker();
        transport.disconnectImmediately();

        if (recordHistory && currentConfig != null && sessionInitTimeMs > 0L) {
            persistSessionMetadata(currentConfig, terminalStatus, errorMessage);
        }

        sessionActive = false;
        paused = false;

        StreamingTelemetry current = stateRepository.getCurrentTelemetry();
        stateRepository.updateTelemetry(current.toBuilder()
                .setStatus(terminalStatus)
                .setPaused(false)
                .setUploadBitrateKbps(0)
                .setErrorMessage(errorMessage)
                .setLastEventMessage(errorMessage != null ? errorMessage : terminalStatus.getLabel())
                .build());

        if (recordHistory) {
            stateRepository.appendEvent("Broadcast ended (" + terminalStatus.getLabel() + ").");
        }
        currentConfig = null;
        stopping = false;
    }

    private void persistSessionMetadata(
            @NonNull StreamingConfig config,
            @NonNull StreamingStatus terminalStatus,
            @Nullable String errorMessage) {
        long endMs = System.currentTimeMillis();
        long startRef = liveStartTimeMs > 0L ? liveStartTimeMs : sessionInitTimeMs;
        long durationSec = Math.max(0L, (endMs - startRef) / 1000L);
        int avgBitrate = bitrateSamples > 0 ? (bitrateSumKbps / bitrateSamples) : 0;

        StreamingSession session = new StreamingSession();
        session.setPlatform(config.getPlatform());
        session.setStreamTitle(config.getStreamTitle());
        session.setStatusLabel(terminalStatus.getLabel());
        session.setStartTimeMs(startRef);
        session.setEndTimeMs(endMs);
        session.setDurationSeconds(durationSec);
        session.setResolutionLabel(config.getWidth() + "x" + config.getHeight());
        session.setFps(config.getFps());
        session.setAverageBitrateKbps(avgBitrate);
        session.setDroppedFrames(stateRepository.getCurrentTelemetry().getDroppedFrames());
        session.setErrorMessage(errorMessage);

        scheduler.execute(() -> historyRepository.insertSession(session));
    }

    public void setPaused(boolean paused) {
        this.paused = paused;
        StreamingTelemetry current = stateRepository.getCurrentTelemetry();
        stateRepository.updateTelemetry(current.toBuilder()
                .setPaused(paused)
                .setLastEventMessage(paused ? "Broadcast paused" : "Broadcast resumed")
                .build());
        stateRepository.appendEvent(paused ? "Stream paused by user." : "Stream resumed by user.");
    }

    public void onNetworkStateChanged(boolean connected, @NonNull String label) {
        StreamingTelemetry current = stateRepository.getCurrentTelemetry();
        stateRepository.updateTelemetry(current.toBuilder()
                .setNetworkConnected(connected)
                .setNetworkLabel(label)
                .build());
    }

    public void onCaptureStatusChanged(boolean screenActive, boolean audioActive, @NonNull String audioMessage) {
        StreamingTelemetry current = stateRepository.getCurrentTelemetry();
        stateRepository.updateTelemetry(current.toBuilder()
                .setScreenCaptureActive(screenActive)
                .setInternalAudioActive(audioActive)
                .setInternalAudioStatusText(audioMessage)
                .build());
    }

    private void startDurationTicker() {
        stopDurationTicker();
        durationTicker = scheduler.scheduleAtFixedRate(() -> {
            if (!sessionActive || liveStartTimeMs <= 0L) return;
            long durationSec = Math.max(0L, (System.currentTimeMillis() - liveStartTimeMs) / 1000L);
            StreamingTelemetry current = stateRepository.getCurrentTelemetry();
            stateRepository.updateTelemetry(current.toBuilder()
                    .setDurationSeconds(durationSec)
                    .build());
        }, 1, 1, TimeUnit.SECONDS);
    }

    private void stopDurationTicker() {
        if (durationTicker != null) {
            durationTicker.cancel(false);
            durationTicker = null;
        }
    }

    private void updateStatus(@NonNull StreamingStatus status, @Nullable String errorMessage, @NonNull String eventMsg) {
        StreamingTelemetry current = stateRepository.getCurrentTelemetry();
        StreamingTelemetry.Builder builder = current.toBuilder()
                .setStatus(status)
                .setErrorMessage(errorMessage)
                .setLastEventMessage(eventMsg);
        if (currentConfig != null) {
            builder.setPlatform(currentConfig.getPlatform())
                    .setResolutionLabel(currentConfig.getWidth() + "x" + currentConfig.getHeight())
                    .setFps(currentConfig.getFps());
        }
        stateRepository.updateTelemetry(builder.build());
    }

    // ==================== MediaEncoderManager.EncodedMediaSink ====================

    @Override
    public void onVideoCodecConfig(@NonNull byte[] sps, @NonNull byte[] pps) {
        transport.sendVideoConfig(sps, pps);
    }

    @Override
    public void onVideoFrame(@NonNull byte[] annexBData, long timestampMs, boolean isKeyFrame) {
        if (!paused) {
            transport.sendVideoFrame(annexBData, timestampMs, isKeyFrame);
        }
    }

    @Override
    public void onAudioCodecConfig(@NonNull byte[] audioSpecificConfig) {
        transport.sendAudioConfig(audioSpecificConfig);
    }

    @Override
    public void onAudioFrame(@NonNull byte[] aacData, long timestampMs) {
        if (!paused) {
            transport.sendAudioFrame(aacData, timestampMs);
        }
    }

    @Override
    public void onEncoderError(@NonNull String message) {
        stateRepository.appendEvent("Encoder error: " + message);
        stopStreamingInternal(StreamingStatus.FAILED, message, true);
        if (onFatalStopCallback != null) {
            mainHandler.post(onFatalStopCallback);
        }
    }
}
