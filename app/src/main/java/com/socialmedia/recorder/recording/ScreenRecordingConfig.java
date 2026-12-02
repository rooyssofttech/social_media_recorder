package com.socialmedia.recorder.recording;

import androidx.annotation.NonNull;

import com.socialmedia.recorder.models.UserSettings;

/**
 * Immutable capture configuration snapshot for a single MediaProjection streaming session.
 */
public class ScreenRecordingConfig {
    private final int width;
    private final int height;
    private final int densityDpi;
    private final int fps;
    private final int videoBitrateBps;
    private final int keyframeIntervalSec;
    private final int audioBitrateBps;
    private final int audioSampleRateHz;
    private final boolean internalAudioEnabled;

    public ScreenRecordingConfig(
            int width,
            int height,
            int densityDpi,
            int fps,
            int videoBitrateBps,
            int keyframeIntervalSec,
            int audioBitrateBps,
            int audioSampleRateHz,
            boolean internalAudioEnabled) {
        this.width = alignEven(width);
        this.height = alignEven(height);
        this.densityDpi = densityDpi;
        this.fps = fps;
        this.videoBitrateBps = videoBitrateBps;
        this.keyframeIntervalSec = keyframeIntervalSec;
        this.audioBitrateBps = audioBitrateBps;
        this.audioSampleRateHz = audioSampleRateHz;
        this.internalAudioEnabled = internalAudioEnabled;
    }

    @NonNull
    public static ScreenRecordingConfig fromSettings(@NonNull UserSettings settings, int displayWidthPx, int displayHeightPx, int densityDpi) {
        int baseShort = Math.min(settings.getVideoWidth(), settings.getVideoHeight());
        int baseLong = Math.max(settings.getVideoWidth(), settings.getVideoHeight());
        boolean portrait = displayHeightPx >= displayWidthPx;
        int targetW = portrait ? baseShort : baseLong;
        int targetH = portrait ? baseLong : baseShort;

        // Preserve display aspect ratio safely while staying near 720p/1080p bounds
        if (displayWidthPx > 0 && displayHeightPx > 0) {
            float aspect = (float) displayWidthPx / (float) displayHeightPx;
            if (portrait) {
                targetH = alignEven(Math.round(targetW / aspect));
            } else {
                targetW = alignEven(Math.round(targetH * aspect));
            }
        }

        return new ScreenRecordingConfig(
                targetW,
                targetH,
                densityDpi,
                settings.getFps(),
                settings.getVideoBitrateBps(),
                settings.getKeyframeIntervalSec(),
                settings.getAudioBitrateBps(),
                settings.getAudioSampleRateHz(),
                settings.isCaptureInternalAudio()
        );
    }

    private static int alignEven(int v) {
        int clamped = Math.max(2, v);
        return (clamped % 2 == 0) ? clamped : (clamped - 1);
    }

    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public int getDensityDpi() { return densityDpi; }
    public int getFps() { return fps; }
    public int getVideoBitrateBps() { return videoBitrateBps; }
    public int getKeyframeIntervalSec() { return keyframeIntervalSec; }
    public int getAudioBitrateBps() { return audioBitrateBps; }
    public int getAudioSampleRateHz() { return audioSampleRateHz; }
    public boolean isInternalAudioEnabled() { return internalAudioEnabled; }

    @NonNull
    public String getResolutionLabel() {
        return width + "x" + height;
    }
}
