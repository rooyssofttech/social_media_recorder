package com.socialmedia.recorder.models;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Lightweight streaming session metadata persisted in SQLite.
 * No local video, audio, or screenshot files are stored.
 */
public class StreamingSession {
    private long id;
    private StreamingPlatform platform;
    private String streamTitle;
    private String statusLabel;
    private long startTimeMs;
    private long endTimeMs;
    private long durationSeconds;
    private String resolutionLabel;
    private int fps;
    private int averageBitrateKbps;
    private long droppedFrames;
    @Nullable
    private String errorMessage;

    public StreamingSession() {
        this.platform = StreamingPlatform.FACEBOOK_LIVE;
        this.streamTitle = "Screen Live Broadcast";
        this.statusLabel = "Stopped";
        this.resolutionLabel = "1280x720";
        this.fps = 30;
    }

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    @NonNull
    public StreamingPlatform getPlatform() {
        return platform;
    }

    public void setPlatform(@NonNull StreamingPlatform platform) {
        this.platform = platform;
    }

    @NonNull
    public String getStreamTitle() {
        return streamTitle != null ? streamTitle : "Screen Live Broadcast";
    }

    public void setStreamTitle(@Nullable String streamTitle) {
        this.streamTitle = streamTitle;
    }

    @NonNull
    public String getStatusLabel() {
        return statusLabel != null ? statusLabel : "Stopped";
    }

    public void setStatusLabel(@Nullable String statusLabel) {
        this.statusLabel = statusLabel;
    }

    public long getStartTimeMs() {
        return startTimeMs;
    }

    public void setStartTimeMs(long startTimeMs) {
        this.startTimeMs = startTimeMs;
    }

    public long getEndTimeMs() {
        return endTimeMs;
    }

    public void setEndTimeMs(long endTimeMs) {
        this.endTimeMs = endTimeMs;
    }

    public long getDurationSeconds() {
        return durationSeconds;
    }

    public void setDurationSeconds(long durationSeconds) {
        this.durationSeconds = durationSeconds;
    }

    @NonNull
    public String getResolutionLabel() {
        return resolutionLabel != null ? resolutionLabel : "1280x720";
    }

    public void setResolutionLabel(@Nullable String resolutionLabel) {
        this.resolutionLabel = resolutionLabel;
    }

    public int getFps() {
        return fps;
    }

    public void setFps(int fps) {
        this.fps = fps;
    }

    public int getAverageBitrateKbps() {
        return averageBitrateKbps;
    }

    public void setAverageBitrateKbps(int averageBitrateKbps) {
        this.averageBitrateKbps = averageBitrateKbps;
    }

    public long getDroppedFrames() {
        return droppedFrames;
    }

    public void setDroppedFrames(long droppedFrames) {
        this.droppedFrames = droppedFrames;
    }

    @Nullable
    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(@Nullable String errorMessage) {
        this.errorMessage = errorMessage;
    }
}
