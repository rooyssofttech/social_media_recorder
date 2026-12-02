package com.socialmedia.recorder.recording;

import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Surface;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Manages Android MediaProjection, VirtualDisplay, rotation resizing, and projection lifecycle.
 * Does not save frames or images locally; renders directly onto MediaCodec's input Surface.
 */
public class ScreenCaptureManager {
    private static final String TAG = "ScreenCaptureManager";
    private static final String VIRTUAL_DISPLAY_NAME = "SocialMediaRecorderDisplay";

    public interface Callback {
        void onProjectionStarted();
        void onProjectionStoppedBySystem();
        void onCaptureError(@NonNull String message);
    }

    private final MediaProjectionManager projectionManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Nullable
    private MediaProjection mediaProjection;
    @Nullable
    private VirtualDisplay virtualDisplay;
    @Nullable
    private MediaProjection.Callback projectionCallback;
    @Nullable
    private Callback listener;

    private volatile boolean capturing = false;

    public ScreenCaptureManager(@NonNull Context context) {
        this.projectionManager = (MediaProjectionManager) context.getApplicationContext()
                .getSystemService(Context.MEDIA_PROJECTION_SERVICE);
    }

    @Nullable
    public Intent createScreenCaptureConsentIntent() {
        return projectionManager != null ? projectionManager.createScreenCaptureIntent() : null;
    }

    @Nullable
    public MediaProjection obtainMediaProjection(int resultCode, @NonNull Intent resultData) {
        if (projectionManager == null) {
            return null;
        }
        return projectionManager.getMediaProjection(resultCode, resultData);
    }

    public synchronized boolean startCapture(
            @NonNull MediaProjection projection,
            @NonNull Surface encoderInputSurface,
            @NonNull ScreenRecordingConfig config,
            @NonNull Callback callback) {
        stopCaptureInternal(false);
        this.mediaProjection = projection;
        this.listener = callback;

        try {
            projectionCallback = new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    Log.i(TAG, "MediaProjection stopped by system/user");
                    boolean wasCapturing = capturing;
                    stopCaptureInternal(false);
                    if (wasCapturing && listener != null) {
                        listener.onProjectionStoppedBySystem();
                    }
                }
            };
            // Required on Android 14+ before createVirtualDisplay
            mediaProjection.registerCallback(projectionCallback, mainHandler);

            virtualDisplay = mediaProjection.createVirtualDisplay(
                    VIRTUAL_DISPLAY_NAME,
                    config.getWidth(),
                    config.getHeight(),
                    config.getDensityDpi(),
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    encoderInputSurface,
                    null,
                    mainHandler);

            capturing = virtualDisplay != null;
            if (capturing) {
                callback.onProjectionStarted();
            } else {
                callback.onCaptureError("Unable to create VirtualDisplay for screen capture.");
            }
            return capturing;
        } catch (Exception e) {
            Log.e(TAG, "Failed to start MediaProjection virtual display", e);
            stopCaptureInternal(false);
            callback.onCaptureError("Screen capture start failed: " + e.getMessage());
            return false;
        }
    }

    public synchronized void updateOrientationAndSize(int width, int height, int densityDpi, @Nullable Surface surface) {
        if (!capturing || virtualDisplay == null) {
            return;
        }
        try {
            if (surface != null) {
                virtualDisplay.setSurface(surface);
            }
            virtualDisplay.resize(width, height, densityDpi);
        } catch (Exception e) {
            Log.w(TAG, "VirtualDisplay resize failed during rotation", e);
        }
    }

    public synchronized void stopCapture() {
        stopCaptureInternal(true);
    }

    private void stopCaptureInternal(boolean stopProjection) {
        capturing = false;
        if (virtualDisplay != null) {
            try {
                virtualDisplay.setSurface(null);
                virtualDisplay.release();
            } catch (Exception ignored) {
            }
            virtualDisplay = null;
        }
        if (mediaProjection != null) {
            if (projectionCallback != null) {
                try {
                    mediaProjection.unregisterCallback(projectionCallback);
                } catch (Exception ignored) {
                }
                projectionCallback = null;
            }
            if (stopProjection) {
                try {
                    mediaProjection.stop();
                } catch (Exception ignored) {
                }
            }
            mediaProjection = null;
        }
    }

    public boolean isCapturing() {
        return capturing;
    }
}
