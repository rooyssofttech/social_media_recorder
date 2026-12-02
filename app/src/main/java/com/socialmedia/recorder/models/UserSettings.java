package com.socialmedia.recorder.models;

import androidx.annotation.NonNull;

/**
 * Persisted user configuration for real-time screen capture, internal audio, and overlay behavior.
 */
public class UserSettings {
    private StreamingPlatform selectedPlatform = StreamingPlatform.FACEBOOK_LIVE;
    private int videoWidth = 1280;
    private int videoHeight = 720;
    private int fps = 30;
    private int videoBitrateBps = 2_500_000;
    private int keyframeIntervalSec = 2;
    private int audioBitrateBps = 128_000;
    private int audioSampleRateHz = 44_100;
    private boolean captureInternalAudio = true;
    private boolean autoReconnect = true;
    private int reconnectDelaySec = 3;
    private int overlayX = 36;
    private int overlayY = 220;
    private float overlayScale = 1.0f;
    private boolean overlayMinimized = false;
    private boolean overlayAutoLaunch = true;
    private String streamTitle = "Live Screen Broadcast";
    private String facebookAppId = "";
    private String instagramAppId = "";

    @NonNull
    public StreamingPlatform getSelectedPlatform() {
        return selectedPlatform;
    }

    public void setSelectedPlatform(@NonNull StreamingPlatform selectedPlatform) {
        this.selectedPlatform = selectedPlatform;
    }

    public int getVideoWidth() {
        return videoWidth;
    }

    public void setVideoWidth(int videoWidth) {
        this.videoWidth = videoWidth;
    }

    public int getVideoHeight() {
        return videoHeight;
    }

    public void setVideoHeight(int videoHeight) {
        this.videoHeight = videoHeight;
    }

    public int getFps() {
        return fps;
    }

    public void setFps(int fps) {
        this.fps = fps;
    }

    public int getVideoBitrateBps() {
        return videoBitrateBps;
    }

    public void setVideoBitrateBps(int videoBitrateBps) {
        this.videoBitrateBps = videoBitrateBps;
    }

    public int getKeyframeIntervalSec() {
        return keyframeIntervalSec;
    }

    public void setKeyframeIntervalSec(int keyframeIntervalSec) {
        this.keyframeIntervalSec = keyframeIntervalSec;
    }

    public int getAudioBitrateBps() {
        return audioBitrateBps;
    }

    public void setAudioBitrateBps(int audioBitrateBps) {
        this.audioBitrateBps = audioBitrateBps;
    }

    public int getAudioSampleRateHz() {
        return audioSampleRateHz;
    }

    public void setAudioSampleRateHz(int audioSampleRateHz) {
        this.audioSampleRateHz = audioSampleRateHz;
    }

    public boolean isCaptureInternalAudio() {
        return captureInternalAudio;
    }

    public void setCaptureInternalAudio(boolean captureInternalAudio) {
        this.captureInternalAudio = captureInternalAudio;
    }

    public boolean isAutoReconnect() {
        return autoReconnect;
    }

    public void setAutoReconnect(boolean autoReconnect) {
        this.autoReconnect = autoReconnect;
    }

    public int getReconnectDelaySec() {
        return reconnectDelaySec;
    }

    public void setReconnectDelaySec(int reconnectDelaySec) {
        this.reconnectDelaySec = reconnectDelaySec;
    }

    public int getOverlayX() {
        return overlayX;
    }

    public void setOverlayX(int overlayX) {
        this.overlayX = overlayX;
    }

    public int getOverlayY() {
        return overlayY;
    }

    public void setOverlayY(int overlayY) {
        this.overlayY = overlayY;
    }

    public float getOverlayScale() {
        return overlayScale;
    }

    public void setOverlayScale(float overlayScale) {
        this.overlayScale = overlayScale;
    }

    public boolean isOverlayMinimized() {
        return overlayMinimized;
    }

    public void setOverlayMinimized(boolean overlayMinimized) {
        this.overlayMinimized = overlayMinimized;
    }

    public boolean isOverlayAutoLaunch() {
        return overlayAutoLaunch;
    }

    public void setOverlayAutoLaunch(boolean overlayAutoLaunch) {
        this.overlayAutoLaunch = overlayAutoLaunch;
    }

    @NonNull
    public String getStreamTitle() {
        return streamTitle != null ? streamTitle : "Live Screen Broadcast";
    }

    public void setStreamTitle(@NonNull String streamTitle) {
        this.streamTitle = streamTitle;
    }

    @NonNull
    public String getFacebookAppId() {
        return facebookAppId != null ? facebookAppId : "";
    }

    public void setFacebookAppId(@NonNull String facebookAppId) {
        this.facebookAppId = facebookAppId;
    }

    @NonNull
    public String getInstagramAppId() {
        return instagramAppId != null ? instagramAppId : "";
    }

    public void setInstagramAppId(@NonNull String instagramAppId) {
        this.instagramAppId = instagramAppId;
    }

    @NonNull
    public String getResolutionLabel() {
        return videoWidth + "x" + videoHeight;
    }
}
