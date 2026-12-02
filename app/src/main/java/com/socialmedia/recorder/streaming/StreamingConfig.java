package com.socialmedia.recorder.streaming;

import androidx.annotation.NonNull;

import com.socialmedia.recorder.models.StreamingPlatform;
import com.socialmedia.recorder.models.UserSettings;

/**
 * Runtime destination & quality configuration for a live broadcast session.
 * Stream keys stay only in memory during active streaming and are never logged.
 */
public class StreamingConfig {
    private final StreamingPlatform platform;
    private final String rtmpUrl;
    private final String streamKey;
    private final String streamTitle;
    private final int width;
    private final int height;
    private final int fps;
    private final int videoBitrateBps;
    private final int audioBitrateBps;
    private final int audioSampleRateHz;
    private final boolean internalAudioEnabled;
    private final boolean autoReconnect;
    private final int reconnectDelaySec;

    public StreamingConfig(
            @NonNull StreamingPlatform platform,
            @NonNull String rtmpUrl,
            @NonNull String streamKey,
            @NonNull String streamTitle,
            int width,
            int height,
            int fps,
            int videoBitrateBps,
            int audioBitrateBps,
            int audioSampleRateHz,
            boolean internalAudioEnabled,
            boolean autoReconnect,
            int reconnectDelaySec) {
        this.platform = platform;
        this.rtmpUrl = rtmpUrl.trim();
        this.streamKey = streamKey.trim();
        this.streamTitle = streamTitle;
        this.width = width;
        this.height = height;
        this.fps = fps;
        this.videoBitrateBps = videoBitrateBps;
        this.audioBitrateBps = audioBitrateBps;
        this.audioSampleRateHz = audioSampleRateHz;
        this.internalAudioEnabled = internalAudioEnabled;
        this.autoReconnect = autoReconnect;
        this.reconnectDelaySec = reconnectDelaySec;
    }

    @NonNull
    public static StreamingConfig fromUserSettings(
            @NonNull UserSettings settings,
            @NonNull String rtmpUrl,
            @NonNull String streamKey,
            int captureWidth,
            int captureHeight) {
        return new StreamingConfig(
                settings.getSelectedPlatform(),
                rtmpUrl,
                streamKey,
                settings.getStreamTitle(),
                captureWidth,
                captureHeight,
                settings.getFps(),
                settings.getVideoBitrateBps(),
                settings.getAudioBitrateBps(),
                settings.getAudioSampleRateHz(),
                settings.isCaptureInternalAudio(),
                settings.isAutoReconnect(),
                settings.getReconnectDelaySec()
        );
    }

    @NonNull public StreamingPlatform getPlatform() { return platform; }
    @NonNull public String getRtmpUrl() { return rtmpUrl; }
    @NonNull public String getStreamKey() { return streamKey; }
    @NonNull public String getStreamTitle() { return streamTitle; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public int getFps() { return fps; }
    public int getVideoBitrateBps() { return videoBitrateBps; }
    public int getAudioBitrateBps() { return audioBitrateBps; }
    public int getAudioSampleRateHz() { return audioSampleRateHz; }
    public boolean isInternalAudioEnabled() { return internalAudioEnabled; }
    public boolean isAutoReconnect() { return autoReconnect; }
    public int getReconnectDelaySec() { return reconnectDelaySec; }

    @NonNull
    public String getMaskedDestination() {
        return rtmpUrl.isEmpty() ? "(unconfigured)" : rtmpUrl + "/****";
    }
}
