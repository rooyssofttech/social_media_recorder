package com.socialmedia.recorder.services;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.socialmedia.recorder.encoder.MediaEncoderManager;
import com.socialmedia.recorder.models.PlatformAccount;
import com.socialmedia.recorder.models.StreamingPlatform;
import com.socialmedia.recorder.models.UserSettings;
import com.socialmedia.recorder.platforms.CustomRtmpManager;
import com.socialmedia.recorder.platforms.FacebookLiveManager;
import com.socialmedia.recorder.platforms.InstagramLiveManager;
import com.socialmedia.recorder.repositories.SettingsRepository;
import com.socialmedia.recorder.repositories.StreamingStateRepository;
import com.socialmedia.recorder.streaming.LiveStreamingManager;
import com.socialmedia.recorder.streaming.StreamingConfig;
import com.socialmedia.recorder.streaming.StreamingStatus;
import com.socialmedia.recorder.utils.NetworkMonitor;
import com.socialmedia.recorder.utils.NotificationHelper;

/**
 * Background Foreground Service managing real-time RTMP/RTMPS connection, timestamps, and network health.
 */
public class LiveStreamingService extends Service {
    public static final String ACTION_START_STREAM = "com.socialmedia.recorder.action.START_STREAM";
    public static final String ACTION_STOP_STREAM = "com.socialmedia.recorder.action.STOP_STREAM";
    public static final String ACTION_PAUSE_STREAM = "com.socialmedia.recorder.action.PAUSE_STREAM";
    public static final String ACTION_RESUME_STREAM = "com.socialmedia.recorder.action.RESUME_STREAM";

    public static final String EXTRA_CAPTURE_WIDTH = "extra_capture_width";
    public static final String EXTRA_CAPTURE_HEIGHT = "extra_capture_height";

    @Nullable
    private static volatile LiveStreamingService activeInstance;

    private LiveStreamingManager streamingManager;
    private NetworkMonitor networkMonitor;
    private StreamingStateRepository stateRepository;

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
        streamingManager = new LiveStreamingManager(this);
        stateRepository = StreamingStateRepository.getInstance(this);
        networkMonitor = new NetworkMonitor(this, (connected, label) -> {
            if (streamingManager != null) {
                streamingManager.onNetworkStateChanged(connected, label);
            }
        });
        networkMonitor.start();
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        startForegroundCompat("Preparing live broadcast transport...");
        String action = intent != null ? intent.getAction() : null;

        if (ACTION_START_STREAM.equals(action)) {
            int width = intent.getIntExtra(EXTRA_CAPTURE_WIDTH, 1280);
            int height = intent.getIntExtra(EXTRA_CAPTURE_HEIGHT, 720);
            startLiveStream(width, height);
        } else if (ACTION_PAUSE_STREAM.equals(action)) {
            if (streamingManager != null) {
                streamingManager.setPaused(true);
            }
        } else if (ACTION_RESUME_STREAM.equals(action)) {
            if (streamingManager != null) {
                streamingManager.setPaused(false);
            }
        } else if (ACTION_STOP_STREAM.equals(action)) {
            stopLiveStream();
        }
        return START_NOT_STICKY;
    }

    private void startLiveStream(int width, int height) {
        SettingsRepository settingsRepo = SettingsRepository.getInstance(this);
        UserSettings settings = settingsRepo.getSettings();
        StreamingPlatform platform = settings.getSelectedPlatform();

        String rtmpUrl = "";
        String streamKey = null;

        if (platform == StreamingPlatform.FACEBOOK_LIVE) {
            FacebookLiveManager fb = new FacebookLiveManager(this);
            PlatformAccount acct = fb.getAccount();
            rtmpUrl = acct.getRtmpIngestUrl();
            streamKey = fb.getDecryptedStreamKey();
            if (streamKey == null || streamKey.isEmpty()) {
                // Attempt live_videos provisioning if OAuth token is present
                fb.provisionLiveBroadcast(settings.getStreamTitle(), new FacebookLiveManager.Callback() {
                    @Override
                    public void onSuccess(@NonNull PlatformAccount provisioned) {
                        String key = fb.getDecryptedStreamKey();
                        if (key != null && !key.isEmpty()) {
                            launchTransport(settings, provisioned.getRtmpIngestUrl(), key, width, height);
                        } else {
                            failAndStopRecording("Facebook Live Producer stream key is not configured.");
                        }
                    }

                    @Override
                    public void onError(@NonNull String message) {
                        failAndStopRecording(message);
                    }
                });
                return;
            }
        } else if (platform == StreamingPlatform.INSTAGRAM_LIVE) {
            InstagramLiveManager ig = new InstagramLiveManager(this);
            PlatformAccount acct = ig.getAccount();
            rtmpUrl = acct.getRtmpIngestUrl();
            streamKey = ig.getDecryptedStreamKey();
        } else {
            CustomRtmpManager custom = new CustomRtmpManager(this);
            PlatformAccount acct = custom.getAccount();
            rtmpUrl = acct.getRtmpIngestUrl();
            streamKey = custom.getDecryptedStreamKey();
        }

        if (rtmpUrl.isEmpty() || streamKey == null || streamKey.isEmpty()) {
            failAndStopRecording("Platform account or official RTMP/Stream Key is not configured for "
                    + platform.getDisplayName() + ".");
            return;
        }

        launchTransport(settings, rtmpUrl, streamKey, width, height);
    }

    private void launchTransport(
            @NonNull UserSettings settings,
            @NonNull String rtmpUrl,
            @NonNull String streamKey,
            int width,
            int height) {
        StreamingConfig config = StreamingConfig.fromUserSettings(settings, rtmpUrl, streamKey, width, height);
        updateNotification("Streaming to " + settings.getSelectedPlatform().getDisplayName());
        streamingManager.startStreaming(config, () -> {
            // Fatal stream error -> stop screen & internal audio capture service cleanly
            Intent stopCapture = new Intent(this, RecordingForegroundService.class);
            stopCapture.setAction(RecordingForegroundService.ACTION_STOP_CAPTURE);
            startService(stopCapture);
            stopSelf();
        });
    }

    private void failAndStopRecording(@NonNull String errorMessage) {
        stateRepository.appendEvent("Cannot start stream: " + errorMessage);
        stateRepository.updateTelemetry(stateRepository.getCurrentTelemetry().toBuilder()
                .setStatus(StreamingStatus.FAILED)
                .setErrorMessage(errorMessage)
                .setLastEventMessage(errorMessage)
                .build());
        Intent stopCapture = new Intent(this, RecordingForegroundService.class);
        stopCapture.setAction(RecordingForegroundService.ACTION_STOP_CAPTURE);
        startService(stopCapture);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void stopLiveStream() {
        if (streamingManager != null) {
            streamingManager.stopStreaming();
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Nullable
    public static MediaEncoderManager.EncodedMediaSink getActiveEncodedSink() {
        LiveStreamingService service = activeInstance;
        return service != null ? service.streamingManager : null;
    }

    public static void notifyCaptureStatus(boolean screenActive, boolean audioActive, @NonNull String audioMsg) {
        LiveStreamingService service = activeInstance;
        if (service != null && service.streamingManager != null) {
            service.streamingManager.onCaptureStatusChanged(screenActive, audioActive, audioMsg);
        }
    }

    public static void startStream(@NonNull Context context, int captureWidth, int captureHeight) {
        Intent intent = new Intent(context, LiveStreamingService.class);
        intent.setAction(ACTION_START_STREAM);
        intent.putExtra(EXTRA_CAPTURE_WIDTH, captureWidth);
        intent.putExtra(EXTRA_CAPTURE_HEIGHT, captureHeight);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    public static void stopStream(@NonNull Context context) {
        Intent intent = new Intent(context, LiveStreamingService.class);
        intent.setAction(ACTION_STOP_STREAM);
        context.startService(intent);
    }

    private void startForegroundCompat(@NonNull String text) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                    NotificationHelper.NOTIFICATION_ID_STREAMING,
                    NotificationHelper.buildStreamingNotification(this, text),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(
                    NotificationHelper.NOTIFICATION_ID_STREAMING,
                    NotificationHelper.buildStreamingNotification(this, text));
        }
    }

    private void updateNotification(@NonNull String text) {
        android.app.NotificationManager nm = getSystemService(android.app.NotificationManager.class);
        if (nm != null) {
            nm.notify(
                    NotificationHelper.NOTIFICATION_ID_STREAMING,
                    NotificationHelper.buildStreamingNotification(this, text));
        }
    }

    @Override
    public void onDestroy() {
        if (networkMonitor != null) {
            networkMonitor.stop();
        }
        if (streamingManager != null) {
            streamingManager.stopStreaming();
        }
        activeInstance = null;
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
