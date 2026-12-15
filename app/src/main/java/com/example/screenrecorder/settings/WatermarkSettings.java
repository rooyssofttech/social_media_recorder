package com.example.screenrecorder.settings;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

/**
 * Persists user preferences for custom video watermarks, audio source, and video quality.
 */
public class WatermarkSettings {

    private static final String PREFS_NAME = "screen_recorder_prefs";

    private static final String KEY_WATERMARK_ENABLED = "watermark_enabled";
    private static final String KEY_WATERMARK_TEXT = "watermark_text";
    private static final String KEY_WATERMARK_POSITION = "watermark_position";
    private static final String KEY_WATERMARK_SIZE = "watermark_size";
    private static final String KEY_WATERMARK_OPACITY = "watermark_opacity";
    private static final String KEY_WATERMARK_COLOR = "watermark_color";
    private static final String KEY_AUDIO_MODE = "audio_mode";
    private static final String KEY_VIDEO_QUALITY = "video_quality";
    private static final String KEY_CREATOR_TRANSFORM = "creator_transform_enabled";
    private static final String KEY_MIRROR_VIDEO = "mirror_video_enabled";

    public static final int POS_TOP_LEFT = 0;
    public static final int POS_TOP_RIGHT = 1;
    public static final int POS_BOTTOM_LEFT = 2;
    public static final int POS_BOTTOM_RIGHT = 3;
    public static final int POS_CENTER = 4;

    public static final int AUDIO_INTERNAL = 0;
    public static final int AUDIO_MIC = 1;
    public static final int AUDIO_INTERNAL_AND_MIC = 2;
    public static final int AUDIO_NONE = 3;

    public static final int QUALITY_720P = 0;
    public static final int QUALITY_1080P = 1;

    private final SharedPreferences prefs;

    public WatermarkSettings(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public boolean isWatermarkEnabled() {
        return prefs.getBoolean(KEY_WATERMARK_ENABLED, true);
    }

    public void setWatermarkEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_WATERMARK_ENABLED, enabled).apply();
    }

    public String getWatermarkText() {
        return prefs.getString(KEY_WATERMARK_TEXT, "My Watermark");
    }

    public void setWatermarkText(String text) {
        prefs.edit().putString(KEY_WATERMARK_TEXT, text == null ? "" : text.trim()).apply();
    }

    public int getWatermarkPosition() {
        return prefs.getInt(KEY_WATERMARK_POSITION, POS_BOTTOM_RIGHT);
    }

    public void setWatermarkPosition(int position) {
        prefs.edit().putInt(KEY_WATERMARK_POSITION, position).apply();
    }

    public int getWatermarkSize() {
        return prefs.getInt(KEY_WATERMARK_SIZE, 24);
    }

    public void setWatermarkSize(int size) {
        prefs.edit().putInt(KEY_WATERMARK_SIZE, Math.max(12, Math.min(48, size))).apply();
    }

    public int getWatermarkOpacity() {
        return prefs.getInt(KEY_WATERMARK_OPACITY, 85);
    }

    public void setWatermarkOpacity(int opacityPercent) {
        prefs.edit().putInt(KEY_WATERMARK_OPACITY, Math.max(15, Math.min(100, opacityPercent))).apply();
    }

    public int getWatermarkColor() {
        return prefs.getInt(KEY_WATERMARK_COLOR, Color.WHITE);
    }

    public void setWatermarkColor(int color) {
        prefs.edit().putInt(KEY_WATERMARK_COLOR, color).apply();
    }

    public int getAudioMode() {
        return prefs.getInt(KEY_AUDIO_MODE, AUDIO_INTERNAL);
    }

    public void setAudioMode(int mode) {
        prefs.edit().putInt(KEY_AUDIO_MODE, mode).apply();
    }

    public int getVideoQuality() {
        return prefs.getInt(KEY_VIDEO_QUALITY, QUALITY_1080P);
    }

    public void setVideoQuality(int quality) {
        prefs.edit().putInt(KEY_VIDEO_QUALITY, quality).apply();
    }

    public boolean isCreatorTransformEnabled() {
        return prefs.getBoolean(KEY_CREATOR_TRANSFORM, true);
    }

    public void setCreatorTransformEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_CREATOR_TRANSFORM, enabled).apply();
    }

    public boolean isMirrorVideoEnabled() {
        return prefs.getBoolean(KEY_MIRROR_VIDEO, false);
    }

    public void setMirrorVideoEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_MIRROR_VIDEO, enabled).apply();
    }
}
