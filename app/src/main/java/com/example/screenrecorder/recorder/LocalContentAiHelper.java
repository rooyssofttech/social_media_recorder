package com.example.screenrecorder.recorder;

import android.content.Context;
import android.content.SharedPreferences;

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

    private static final String PREFS_NAME = "recorder_local_ai";

    public static void recordSessionUsage(Context context, boolean isLive, boolean isPortrait) {
        if (context == null) return;
        final Context appCtx = context.getApplicationContext();
        new Thread(() -> {
            try {
                SharedPreferences prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                int liveCount = prefs.getInt("live_count", 0) + (isLive ? 1 : 0);
                int studioCount = prefs.getInt("studio_count", 0) + (isLive ? 0 : 1);
                int portraitCount = prefs.getInt("portrait_count", 0) + (isPortrait ? 1 : 0);
                prefs.edit()
                        .putInt("live_count", liveCount)
                        .putInt("studio_count", studioCount)
                        .putInt("portrait_count", portraitCount)
                        .apply();
            } catch (Exception ignored) {
            }
        }).start();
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
