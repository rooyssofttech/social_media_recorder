package com.socialmedia.recorder.services;

import android.app.Activity;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.os.IBinder;
import android.view.Surface;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.socialmedia.recorder.audio.InternalAudioCaptureManager;
import com.socialmedia.recorder.encoder.MediaEncoderManager;
import com.socialmedia.recorder.models.UserSettings;
import com.socialmedia.recorder.recording.ScreenCaptureManager;
import com.socialmedia.recorder.recording.ScreenRecordingConfig;
import com.socialmedia.recorder.repositories.SettingsRepository;
import com.socialmedia.recorder.repositories.StreamingStateRepository;
import com.socialmedia.recorder.streaming.StreamingStatus;
import com.socialmedia.recorder.utils.DeviceCapabilityHelper;
import com.socialmedia.recorder.utils.NotificationHelper;

/**
 * Foreground Service owning MediaProjection screen capture, Internal AudioPlaybackCapture (NO mic),
 * and hardware H.264/AAC encoders streaming directly to LiveStreamingService with zero local files.
 */
public class RecordingForegroundService extends Service {
    public static final String ACTION_START_CAPTURE = "com.socialmedia.recorder.action.START_CAPTURE";
    public static final String ACTION_STOP_CAPTURE = "com.socialmedia.recorder.action.STOP_CAPTURE";
    public static final String ACTION_PAUSE_CAPTURE = "com.socialmedia.recorder.action.PAUSE_CAPTURE";
    public static final String ACTION_RESUME_CAPTURE = "com.socialmedia.recorder.action.RESUME_CAPTURE";

    public static final String EXTRA_RESULT_CODE = "extra_result_code";
    public static final String EXTRA_RESULT_DATA = "extra_result_data";

    private ScreenCaptureManager screenCaptureManager;
    private InternalAudioCaptureManager audioCaptureManager;
    private MediaEncoderManager encoderManager;
    private StreamingStateRepository stateRepository;

    @Nullable
    private ScreenRecordingConfig activeConfig;
    private volatile boolean captureRunning = false;
    private volatile boolean paused = false;

    private final MediaEncoderManager.EncodedMediaSink forwardingSink = new MediaEncoderManager.EncodedMediaSink() {
        @Override
        public void onVideoCodecConfig(@NonNull byte[] sps, @NonNull byte[] pps) {
            MediaEncoderManager.EncodedMediaSink target = LiveStreamingService.getActiveEncodedSink();
            if (target != null) target.onVideoCodecConfig(sps, pps);
        }

        @Override
        public void onVideoFrame(@NonNull byte[] annexBData, long timestampMs, boolean isKeyFrame) {
            MediaEncoderManager.EncodedMediaSink target = LiveStreamingService.getActiveEncodedSink();
            if (target != null) target.onVideoFrame(annexBData, timestampMs, isKeyFrame);
        }

        @Override
        public void onAudioCodecConfig(@NonNull byte[] audioSpecificConfig) {
            MediaEncoderManager.EncodedMediaSink target = LiveStreamingService.getActiveEncodedSink();
            if (target != null) target.onAudioCodecConfig(audioSpecificConfig);
        }

        @Override
        public void onAudioFrame(@NonNull byte[] aacData, long timestampMs) {
            MediaEncoderManager.EncodedMediaSink target = LiveStreamingService.getActiveEncodedSink();
            if (target != null) target.onAudioFrame(aacData, timestampMs);
        }

        @Override
        public void onEncoderError(@NonNull String message) {
            MediaEncoderManager.EncodedMediaSink target = LiveStreamingService.getActiveEncodedSink();
            if (target != null) target.onEncoderError(message);
            stopAllCapture();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        screenCaptureManager = new ScreenCaptureManager(this);
        audioCaptureManager = new InternalAudioCaptureManager();
        encoderManager = new MediaEncoderManager();
        stateRepository = StreamingStateRepository.getInstance(this);
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        // Android 14+ requires foreground service promotion before getMediaProjection()
        startForegroundMediaProjectionCompat("Authorized stream capture ready");

        String action = intent != null ? intent.getAction() : null;
        if (ACTION_START_CAPTURE.equals(action) && intent != null) {
            int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
            Intent resultData = getParcelableIntentCompat(intent, EXTRA_RESULT_DATA);
            if (resultCode == Activity.RESULT_OK && resultData != null) {
                startCaptureSession(resultCode, resultData);
            } else {
                stateRepository.updateTelemetry(stateRepository.getCurrentTelemetry().toBuilder()
                        .setStatus(StreamingStatus.FAILED)
                        .setErrorMessage("Screen capture permission was not granted.")
                        .build());
                stopAllCapture();
            }
        } else if (ACTION_PAUSE_CAPTURE.equals(action)) {
            setPaused(true);
        } else if (ACTION_RESUME_CAPTURE.equals(action)) {
            setPaused(false);
        } else if (ACTION_STOP_CAPTURE.equals(action)) {
            stopAllCapture();
        }
        return START_NOT_STICKY;
    }

    private void startCaptureSession(int resultCode, @NonNull Intent resultData) {
        MediaProjection projection = screenCaptureManager.obtainMediaProjection(resultCode, resultData);
        if (projection == null) {
            stateRepository.appendEvent("Failed to obtain MediaProjection token.");
            stopAllCapture();
            return;
        }

        UserSettings settings = SettingsRepository.getInstance(this).getSettings();
        int[] display = DeviceCapabilityHelper.getDisplayMetricsPx(this);
        int clampedFps = DeviceCapabilityHelper.clampFpsForAvc(settings.getFps(), settings.getVideoWidth(), settings.getVideoHeight());
        if (clampedFps != settings.getFps()) {
            settings.setFps(clampedFps);
        }

        activeConfig = ScreenRecordingConfig.fromSettings(settings, display[0], display[1], display[2]);

        // Start transport service first so incoming SPS/PPS/ASC & frames have a ready sink
        LiveStreamingService.startStream(this, activeConfig.getWidth(), activeConfig.getHeight());

        Surface encoderSurface = encoderManager.startEncoders(activeConfig, forwardingSink);
        if (encoderSurface == null) {
            projection.stop();
            stopAllCapture();
            return;
        }

        boolean displayOk = screenCaptureManager.startCapture(
                projection,
                encoderSurface,
                activeConfig,
                new ScreenCaptureManager.Callback() {
                    @Override
                    public void onProjectionStarted() {
                        captureRunning = true;
                        stateRepository.appendEvent("Screen capture started (" + activeConfig.getResolutionLabel()
                                + " @ " + activeConfig.getFps() + " FPS).");
                    }

                    @Override
                    public void onProjectionStoppedBySystem() {
                        stateRepository.appendEvent("Screen capture stopped by system or user.");
                        stopAllCapture();
                    }

                    @Override
                    public void onCaptureError(@NonNull String message) {
                        stateRepository.appendEvent("Screen capture error: " + message);
                        stopAllCapture();
                    }
                });

        if (!displayOk) {
            projection.stop();
            stopAllCapture();
            return;
        }

        if (activeConfig.isInternalAudioEnabled()) {
            boolean audioOk = audioCaptureManager.startCapture(
                    projection,
                    activeConfig.getAudioSampleRateHz(),
                    encoderManager.getSessionStartElapsedNs(),
                    new InternalAudioCaptureManager.PcmConsumer() {
                        @Override
                        public void onPcmData(@NonNull byte[] pcmBytes, int length, long presentationTimeUs) {
                            encoderManager.pushInternalAudioPcm(pcmBytes, length, presentationTimeUs);
                        }

                        @Override
                        public void onAudioStatusChanged(boolean active, @NonNull String statusMessage) {
                            LiveStreamingService.notifyCaptureStatus(captureRunning, active, statusMessage);
                            stateRepository.updateTelemetry(stateRepository.getCurrentTelemetry().toBuilder()
                                    .setScreenCaptureActive(captureRunning)
                                    .setInternalAudioActive(active)
                                    .setInternalAudioStatusText(statusMessage)
                                    .build());
                            if (!active) {
                                stateRepository.appendEvent(statusMessage);
                            }
                        }
                    });
            if (!audioOk) {
                stateRepository.updateTelemetry(stateRepository.getCurrentTelemetry().toBuilder()
                        .setScreenCaptureActive(true)
                        .setInternalAudioActive(false)
                        .setInternalAudioStatusText(InternalAudioCaptureManager.UNAVAILABLE_MESSAGE)
                        .build());
            }
        } else {
            stateRepository.updateTelemetry(stateRepository.getCurrentTelemetry().toBuilder()
                    .setScreenCaptureActive(true)
                    .setInternalAudioActive(false)
                    .setInternalAudioStatusText("Internal audio muted in settings")
                    .build());
        }
    }

    private void setPaused(boolean paused) {
        this.paused = paused;
        encoderManager.setPaused(paused);
        audioCaptureManager.setPaused(paused);
        Intent streamPause = new Intent(this, LiveStreamingService.class);
        streamPause.setAction(paused ? LiveStreamingService.ACTION_PAUSE_STREAM : LiveStreamingService.ACTION_RESUME_STREAM);
        startService(streamPause);
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!captureRunning || activeConfig == null) {
            return;
        }
        UserSettings settings = SettingsRepository.getInstance(this).getSettings();
        int[] display = DeviceCapabilityHelper.getDisplayMetricsPx(this);
        ScreenRecordingConfig rotated = ScreenRecordingConfig.fromSettings(settings, display[0], display[1], display[2]);
        if (rotated.getWidth() != activeConfig.getWidth() || rotated.getHeight() != activeConfig.getHeight()) {
            activeConfig = rotated;
            Surface newSurface = encoderManager.reinitializeVideoEncoder(rotated, forwardingSink);
            if (newSurface != null) {
                screenCaptureManager.updateOrientationAndSize(rotated.getWidth(), rotated.getHeight(), rotated.getDensityDpi(), newSurface);
                encoderManager.requestKeyFrame();
                stateRepository.appendEvent("Screen rotated -> resized stream to " + rotated.getResolutionLabel());
            }
        }
    }

    private void stopAllCapture() {
        captureRunning = false;
        paused = false;
        audioCaptureManager.stopCapture();
        screenCaptureManager.stopCapture();
        encoderManager.stopEncoders();
        LiveStreamingService.stopStream(this);

        stateRepository.updateTelemetry(stateRepository.getCurrentTelemetry().toBuilder()
                .setScreenCaptureActive(false)
                .setInternalAudioActive(false)
                .setInternalAudioStatusText("Standby (Internal Only)")
                .build());

        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    public static void startWithConsent(@NonNull Context context, int resultCode, @NonNull Intent data) {
        Intent intent = new Intent(context, RecordingForegroundService.class);
        intent.setAction(ACTION_START_CAPTURE);
        intent.putExtra(EXTRA_RESULT_CODE, resultCode);
        intent.putExtra(EXTRA_RESULT_DATA, data);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    public static void pauseCapture(@NonNull Context context) {
        Intent intent = new Intent(context, RecordingForegroundService.class);
        intent.setAction(ACTION_PAUSE_CAPTURE);
        context.startService(intent);
    }

    public static void resumeCapture(@NonNull Context context) {
        Intent intent = new Intent(context, RecordingForegroundService.class);
        intent.setAction(ACTION_RESUME_CAPTURE);
        context.startService(intent);
    }

    public static void stopCapture(@NonNull Context context) {
        Intent intent = new Intent(context, RecordingForegroundService.class);
        intent.setAction(ACTION_STOP_CAPTURE);
        context.startService(intent);
    }

    @SuppressWarnings("deprecation")
    @Nullable
    private Intent getParcelableIntentCompat(@NonNull Intent intent, @NonNull String key) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(key, Intent.class);
        }
        return intent.getParcelableExtra(key);
    }

    private void startForegroundMediaProjectionCompat(@NonNull String statusText) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                    NotificationHelper.NOTIFICATION_ID_CAPTURE,
                    NotificationHelper.buildCaptureNotification(this, statusText),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(
                    NotificationHelper.NOTIFICATION_ID_CAPTURE,
                    NotificationHelper.buildCaptureNotification(this, statusText));
        }
    }

    @Override
    public void onDestroy() {
        if (captureRunning) {
            stopAllCapture();
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
