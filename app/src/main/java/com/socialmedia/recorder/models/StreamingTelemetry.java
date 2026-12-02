package com.socialmedia.recorder.models;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.socialmedia.recorder.streaming.StreamingStatus;

/**
 * Immutable telemetry snapshot observed by Dashboard, StreamingStatusActivity, and FloatingOverlayController.
 */
public class StreamingTelemetry {
    private final StreamingStatus status;
    private final StreamingPlatform platform;
    private final boolean screenCaptureActive;
    private final boolean internalAudioActive;
    private final String internalAudioStatusText;
    private final boolean networkConnected;
    private final String networkLabel;
    private final String resolutionLabel;
    private final int fps;
    private final int uploadBitrateKbps;
    private final long durationSeconds;
    private final long droppedFrames;
    private final long videoFramesSent;
    private final long audioFramesSent;
    private final boolean paused;
    private final boolean overlayVisible;
    @Nullable
    private final String errorMessage;
    private final String lastEventMessage;

    private StreamingTelemetry(Builder builder) {
        this.status = builder.status;
        this.platform = builder.platform;
        this.screenCaptureActive = builder.screenCaptureActive;
        this.internalAudioActive = builder.internalAudioActive;
        this.internalAudioStatusText = builder.internalAudioStatusText;
        this.networkConnected = builder.networkConnected;
        this.networkLabel = builder.networkLabel;
        this.resolutionLabel = builder.resolutionLabel;
        this.fps = builder.fps;
        this.uploadBitrateKbps = builder.uploadBitrateKbps;
        this.durationSeconds = builder.durationSeconds;
        this.droppedFrames = builder.droppedFrames;
        this.videoFramesSent = builder.videoFramesSent;
        this.audioFramesSent = builder.audioFramesSent;
        this.paused = builder.paused;
        this.overlayVisible = builder.overlayVisible;
        this.errorMessage = builder.errorMessage;
        this.lastEventMessage = builder.lastEventMessage;
    }

    @NonNull
    public static StreamingTelemetry initial(@NonNull UserSettings settings) {
        return new Builder()
                .setStatus(StreamingStatus.IDLE)
                .setPlatform(settings.getSelectedPlatform())
                .setResolutionLabel(settings.getResolutionLabel())
                .setFps(settings.getFps())
                .setInternalAudioStatusText(settings.isCaptureInternalAudio() ? "Ready (Internal Only)" : "Muted by User")
                .setNetworkLabel("Checking")
                .setLastEventMessage("Stream engine idle. No local recording enabled.")
                .build();
    }

    public Builder toBuilder() {
        return new Builder()
                .setStatus(status)
                .setPlatform(platform)
                .setScreenCaptureActive(screenCaptureActive)
                .setInternalAudioActive(internalAudioActive)
                .setInternalAudioStatusText(internalAudioStatusText)
                .setNetworkConnected(networkConnected)
                .setNetworkLabel(networkLabel)
                .setResolutionLabel(resolutionLabel)
                .setFps(fps)
                .setUploadBitrateKbps(uploadBitrateKbps)
                .setDurationSeconds(durationSeconds)
                .setDroppedFrames(droppedFrames)
                .setVideoFramesSent(videoFramesSent)
                .setAudioFramesSent(audioFramesSent)
                .setPaused(paused)
                .setOverlayVisible(overlayVisible)
                .setErrorMessage(errorMessage)
                .setLastEventMessage(lastEventMessage);
    }

    @NonNull public StreamingStatus getStatus() { return status; }
    @NonNull public StreamingPlatform getPlatform() { return platform; }
    public boolean isScreenCaptureActive() { return screenCaptureActive; }
    public boolean isInternalAudioActive() { return internalAudioActive; }
    @NonNull public String getInternalAudioStatusText() { return internalAudioStatusText; }
    public boolean isNetworkConnected() { return networkConnected; }
    @NonNull public String getNetworkLabel() { return networkLabel; }
    @NonNull public String getResolutionLabel() { return resolutionLabel; }
    public int getFps() { return fps; }
    public int getUploadBitrateKbps() { return uploadBitrateKbps; }
    public long getDurationSeconds() { return durationSeconds; }
    public long getDroppedFrames() { return droppedFrames; }
    public long getVideoFramesSent() { return videoFramesSent; }
    public long getAudioFramesSent() { return audioFramesSent; }
    public boolean isPaused() { return paused; }
    public boolean isOverlayVisible() { return overlayVisible; }
    @Nullable public String getErrorMessage() { return errorMessage; }
    @NonNull public String getLastEventMessage() { return lastEventMessage; }

    public static final class Builder {
        private StreamingStatus status = StreamingStatus.IDLE;
        private StreamingPlatform platform = StreamingPlatform.FACEBOOK_LIVE;
        private boolean screenCaptureActive = false;
        private boolean internalAudioActive = false;
        private String internalAudioStatusText = "Standby (Internal Only)";
        private boolean networkConnected = true;
        private String networkLabel = "Online";
        private String resolutionLabel = "1280x720";
        private int fps = 30;
        private int uploadBitrateKbps = 0;
        private long durationSeconds = 0;
        private long droppedFrames = 0;
        private long videoFramesSent = 0;
        private long audioFramesSent = 0;
        private boolean paused = false;
        private boolean overlayVisible = false;
        @Nullable private String errorMessage = null;
        private String lastEventMessage = "Ready";

        public Builder setStatus(@NonNull StreamingStatus status) { this.status = status; return this; }
        public Builder setPlatform(@NonNull StreamingPlatform platform) { this.platform = platform; return this; }
        public Builder setScreenCaptureActive(boolean screenCaptureActive) { this.screenCaptureActive = screenCaptureActive; return this; }
        public Builder setInternalAudioActive(boolean internalAudioActive) { this.internalAudioActive = internalAudioActive; return this; }
        public Builder setInternalAudioStatusText(@NonNull String text) { this.internalAudioStatusText = text; return this; }
        public Builder setNetworkConnected(boolean networkConnected) { this.networkConnected = networkConnected; return this; }
        public Builder setNetworkLabel(@NonNull String networkLabel) { this.networkLabel = networkLabel; return this; }
        public Builder setResolutionLabel(@NonNull String resolutionLabel) { this.resolutionLabel = resolutionLabel; return this; }
        public Builder setFps(int fps) { this.fps = fps; return this; }
        public Builder setUploadBitrateKbps(int uploadBitrateKbps) { this.uploadBitrateKbps = uploadBitrateKbps; return this; }
        public Builder setDurationSeconds(long durationSeconds) { this.durationSeconds = durationSeconds; return this; }
        public Builder setDroppedFrames(long droppedFrames) { this.droppedFrames = droppedFrames; return this; }
        public Builder setVideoFramesSent(long videoFramesSent) { this.videoFramesSent = videoFramesSent; return this; }
        public Builder setAudioFramesSent(long audioFramesSent) { this.audioFramesSent = audioFramesSent; return this; }
        public Builder setPaused(boolean paused) { this.paused = paused; return this; }
        public Builder setOverlayVisible(boolean overlayVisible) { this.overlayVisible = overlayVisible; return this; }
        public Builder setErrorMessage(@Nullable String errorMessage) { this.errorMessage = errorMessage; return this; }
        public Builder setLastEventMessage(@NonNull String lastEventMessage) { this.lastEventMessage = lastEventMessage; return this; }
        public StreamingTelemetry build() { return new StreamingTelemetry(this); }
    }
}
