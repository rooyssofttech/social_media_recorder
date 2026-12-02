package com.socialmedia.recorder.streaming;

import androidx.annotation.NonNull;

/**
 * Explicit live streaming lifecycle states required across Dashboard, Status screen, and Floating Controller.
 * LIVE is only emitted after the streaming server confirms NetStream.Publish.Start.
 */
public enum StreamingStatus {
    IDLE("Idle"),
    WAITING_FOR_PERMISSION("Waiting for permission"),
    CONNECTING("Connecting"),
    STARTING_STREAM("Starting stream"),
    LIVE("Live"),
    RECONNECTING("Reconnecting"),
    STOPPING("Stopping"),
    STOPPED("Stopped"),
    FAILED("Failed");

    private final String label;

    StreamingStatus(String label) {
        this.label = label;
    }

    @NonNull
    public String getLabel() {
        return label;
    }

    public boolean isStreamingOrStarting() {
        return this == WAITING_FOR_PERMISSION
                || this == CONNECTING
                || this == STARTING_STREAM
                || this == LIVE
                || this == RECONNECTING
                || this == STOPPING;
    }

    public boolean isActiveLive() {
        return this == LIVE || this == RECONNECTING;
    }
}
