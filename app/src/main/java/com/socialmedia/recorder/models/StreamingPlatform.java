package com.socialmedia.recorder.models;

import androidx.annotation.NonNull;

/**
 * Supported live broadcast destination platforms.
 */
public enum StreamingPlatform {
    FACEBOOK_LIVE("facebook_live", "Facebook Live", "Official Meta Graph Live Video API / RTMPS"),
    INSTAGRAM_LIVE("instagram_live", "Instagram Live", "Official Instagram Live Producer / RTMPS"),
    CUSTOM_RTMP("custom_rtmp", "Custom RTMP / RTMPS", "Standard RTMP/RTMPS Ingest Server");

    private final String id;
    private final String displayName;
    private final String subtitle;

    StreamingPlatform(String id, String displayName, String subtitle) {
        this.id = id;
        this.displayName = displayName;
        this.subtitle = subtitle;
    }

    @NonNull
    public String getId() {
        return id;
    }

    @NonNull
    public String getDisplayName() {
        return displayName;
    }

    @NonNull
    public String getSubtitle() {
        return subtitle;
    }

    @NonNull
    public static StreamingPlatform fromId(String id) {
        if (id == null) {
            return FACEBOOK_LIVE;
        }
        for (StreamingPlatform platform : values()) {
            if (platform.id.equalsIgnoreCase(id)) {
                return platform;
            }
        }
        return FACEBOOK_LIVE;
    }
}
