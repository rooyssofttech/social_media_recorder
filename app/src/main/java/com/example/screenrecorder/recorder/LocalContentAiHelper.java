package com.example.screenrecorder.recorder;

import java.util.Locale;

/**
 * 100% On-Device Creator AI Helper.
 * Generates smart video titles, optimal encoding profiles, and creator tips locally
 * without sending any media or metadata to third-party APIs.
 */
public final class LocalContentAiHelper {

    public static final class EncodingRecommendation {
        public final int width;
        public final int height;
        public final int bitrateBps;
        public final int fps;
        public final String summary;

        public EncodingRecommendation(int width, int height, int bitrateBps, int fps, String summary) {
            this.width = width;
            this.height = height;
            this.bitrateBps = bitrateBps;
            this.fps = fps;
            this.summary = summary;
        }
    }

    private LocalContentAiHelper() {
    }

    public static EncodingRecommendation recommendProfile(int screenWidth, int screenHeight, boolean isLiveStream) {
        int w = Math.max(720, screenWidth);
        int h = Math.max(1280, screenHeight);
        if (isLiveStream) {
            return new EncodingRecommendation(
                    Math.min(w, 1080),
                    Math.min(h, 1920),
                    4_500_000,
                    30,
                    "AI Live Profile: 1080p @ 30fps (4.5 Mbps) for stable RTMP streaming"
            );
        }
        return new EncodingRecommendation(
                Math.min(w, 1080),
                Math.min(h, 1920),
                8_000_000,
                60,
                "AI Studio Profile: 1080p @ 60fps (8.0 Mbps) for crisp social media playback"
        );
    }

    public static String suggestSmartTitle(String baseTopic, boolean hasInternalAudio, boolean isPortrait) {
        String topic = (baseTopic == null || baseTopic.trim().isEmpty())
                ? "Screen Session"
                : baseTopic.trim();
        String formatTag = isPortrait ? "Reel/Short" : "HD Tutorial";
        String audioTag = hasInternalAudio ? "with Internal Audio" : "Visual Capture";
        return String.format(Locale.US, "%s (%s • %s)", topic, formatTag, audioTag);
    }
}
