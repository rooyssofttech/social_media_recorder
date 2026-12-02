package com.socialmedia.recorder.repositories;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.socialmedia.recorder.models.PlatformAccount;
import com.socialmedia.recorder.models.StreamingPlatform;
import com.socialmedia.recorder.models.UserSettings;

/**
 * Single source of truth for user stream configuration, overlay preferences, and non-secret platform metadata.
 */
public class SettingsRepository {
    private static final String PREFS_NAME = "smr_user_settings";

    private static final String KEY_PLATFORM = "selected_platform";
    private static final String KEY_WIDTH = "video_width";
    private static final String KEY_HEIGHT = "video_height";
    private static final String KEY_FPS = "video_fps";
    private static final String KEY_VIDEO_BITRATE = "video_bitrate_bps";
    private static final String KEY_KEYFRAME_SEC = "keyframe_interval_sec";
    private static final String KEY_AUDIO_BITRATE = "audio_bitrate_bps";
    private static final String KEY_AUDIO_SAMPLE_RATE = "audio_sample_rate_hz";
    private static final String KEY_CAPTURE_INTERNAL_AUDIO = "capture_internal_audio";
    private static final String KEY_AUTO_RECONNECT = "auto_reconnect";
    private static final String KEY_RECONNECT_DELAY = "reconnect_delay_sec";
    private static final String KEY_OVERLAY_X = "overlay_x";
    private static final String KEY_OVERLAY_Y = "overlay_y";
    private static final String KEY_OVERLAY_SCALE = "overlay_scale";
    private static final String KEY_OVERLAY_MINIMIZED = "overlay_minimized";
    private static final String KEY_OVERLAY_AUTO_LAUNCH = "overlay_auto_launch";
    private static final String KEY_STREAM_TITLE = "stream_title";
    private static final String KEY_FB_APP_ID = "fb_app_id";
    private static final String KEY_IG_APP_ID = "ig_app_id";

    private static volatile SettingsRepository instance;

    private final SharedPreferences prefs;
    private final MutableLiveData<UserSettings> settingsLiveData = new MutableLiveData<>();

    private SettingsRepository(@NonNull Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.settingsLiveData.setValue(loadSettings());
    }

    @NonNull
    public static SettingsRepository getInstance(@NonNull Context context) {
        if (instance == null) {
            synchronized (SettingsRepository.class) {
                if (instance == null) {
                    instance = new SettingsRepository(context);
                }
            }
        }
        return instance;
    }

    @NonNull
    public LiveData<UserSettings> getSettingsLiveData() {
        return settingsLiveData;
    }

    @NonNull
    public synchronized UserSettings getSettings() {
        UserSettings current = settingsLiveData.getValue();
        return current != null ? current : loadSettings();
    }

    @NonNull
    private UserSettings loadSettings() {
        UserSettings s = new UserSettings();
        s.setSelectedPlatform(StreamingPlatform.fromId(
                prefs.getString(KEY_PLATFORM, StreamingPlatform.FACEBOOK_LIVE.getId())));
        s.setVideoWidth(prefs.getInt(KEY_WIDTH, 1280));
        s.setVideoHeight(prefs.getInt(KEY_HEIGHT, 720));
        s.setFps(prefs.getInt(KEY_FPS, 30));
        s.setVideoBitrateBps(prefs.getInt(KEY_VIDEO_BITRATE, 2_500_000));
        s.setKeyframeIntervalSec(prefs.getInt(KEY_KEYFRAME_SEC, 2));
        s.setAudioBitrateBps(prefs.getInt(KEY_AUDIO_BITRATE, 128_000));
        s.setAudioSampleRateHz(prefs.getInt(KEY_AUDIO_SAMPLE_RATE, 44_100));
        s.setCaptureInternalAudio(prefs.getBoolean(KEY_CAPTURE_INTERNAL_AUDIO, true));
        s.setAutoReconnect(prefs.getBoolean(KEY_AUTO_RECONNECT, true));
        s.setReconnectDelaySec(prefs.getInt(KEY_RECONNECT_DELAY, 3));
        s.setOverlayX(prefs.getInt(KEY_OVERLAY_X, 36));
        s.setOverlayY(prefs.getInt(KEY_OVERLAY_Y, 220));
        s.setOverlayScale(prefs.getFloat(KEY_OVERLAY_SCALE, 1.0f));
        s.setOverlayMinimized(prefs.getBoolean(KEY_OVERLAY_MINIMIZED, false));
        s.setOverlayAutoLaunch(prefs.getBoolean(KEY_OVERLAY_AUTO_LAUNCH, true));
        s.setStreamTitle(prefs.getString(KEY_STREAM_TITLE, "Live Screen Broadcast"));
        s.setFacebookAppId(prefs.getString(KEY_FB_APP_ID, ""));
        s.setInstagramAppId(prefs.getString(KEY_IG_APP_ID, ""));
        return s;
    }

    public synchronized void saveSettings(@NonNull UserSettings s) {
        prefs.edit()
                .putString(KEY_PLATFORM, s.getSelectedPlatform().getId())
                .putInt(KEY_WIDTH, s.getVideoWidth())
                .putInt(KEY_HEIGHT, s.getVideoHeight())
                .putInt(KEY_FPS, s.getFps())
                .putInt(KEY_VIDEO_BITRATE, s.getVideoBitrateBps())
                .putInt(KEY_KEYFRAME_SEC, s.getKeyframeIntervalSec())
                .putInt(KEY_AUDIO_BITRATE, s.getAudioBitrateBps())
                .putInt(KEY_AUDIO_SAMPLE_RATE, s.getAudioSampleRateHz())
                .putBoolean(KEY_CAPTURE_INTERNAL_AUDIO, s.isCaptureInternalAudio())
                .putBoolean(KEY_AUTO_RECONNECT, s.isAutoReconnect())
                .putInt(KEY_RECONNECT_DELAY, s.getReconnectDelaySec())
                .putInt(KEY_OVERLAY_X, s.getOverlayX())
                .putInt(KEY_OVERLAY_Y, s.getOverlayY())
                .putFloat(KEY_OVERLAY_SCALE, s.getOverlayScale())
                .putBoolean(KEY_OVERLAY_MINIMIZED, s.isOverlayMinimized())
                .putBoolean(KEY_OVERLAY_AUTO_LAUNCH, s.isOverlayAutoLaunch())
                .putString(KEY_STREAM_TITLE, s.getStreamTitle())
                .putString(KEY_FB_APP_ID, s.getFacebookAppId())
                .putString(KEY_IG_APP_ID, s.getInstagramAppId())
                .apply();
        settingsLiveData.postValue(s);
    }

    public void setSelectedPlatform(@NonNull StreamingPlatform platform) {
        UserSettings s = getSettings();
        s.setSelectedPlatform(platform);
        saveSettings(s);
    }

    public void saveOverlayPosition(int x, int y) {
        UserSettings s = getSettings();
        s.setOverlayX(x);
        s.setOverlayY(y);
        saveSettings(s);
    }

    public void saveOverlayScale(float scale) {
        UserSettings s = getSettings();
        s.setOverlayScale(Math.max(0.8f, Math.min(1.4f, scale)));
        saveSettings(s);
    }

    public void saveOverlayMinimized(boolean minimized) {
        UserSettings s = getSettings();
        s.setOverlayMinimized(minimized);
        saveSettings(s);
    }

    @NonNull
    public PlatformAccount getPlatformAccount(@NonNull StreamingPlatform platform) {
        String p = platform.getId();
        PlatformAccount account = new PlatformAccount(platform);
        account.setAccountId(prefs.getString("acct_id_" + p, ""));
        account.setDisplayName(prefs.getString("acct_name_" + p, "Not connected"));
        account.setAccountType(prefs.getString("acct_type_" + p, "Unconfigured"));
        account.setConnected(prefs.getBoolean("acct_connected_" + p, false));
        account.setLiveEligible(prefs.getBoolean("acct_eligible_" + p, false));
        account.setEligibilityNote(prefs.getString("acct_note_" + p, ""));
        account.setTokenExpiresAtMs(prefs.getLong("acct_exp_" + p, 0L));
        account.setRtmpIngestUrl(prefs.getString("acct_rtmp_" + p, defaultIngestHint(platform)));
        return account;
    }

    public void savePlatformAccount(@NonNull PlatformAccount account) {
        String p = account.getPlatform().getId();
        prefs.edit()
                .putString("acct_id_" + p, account.getAccountId())
                .putString("acct_name_" + p, account.getDisplayName())
                .putString("acct_type_" + p, account.getAccountType())
                .putBoolean("acct_connected_" + p, account.isConnected())
                .putBoolean("acct_eligible_" + p, account.isLiveEligible())
                .putString("acct_note_" + p, account.getEligibilityNote())
                .putLong("acct_exp_" + p, account.getTokenExpiresAtMs())
                .putString("acct_rtmp_" + p, account.getRtmpIngestUrl())
                .apply();
    }

    public void clearPlatformAccount(@NonNull StreamingPlatform platform) {
        String p = platform.getId();
        prefs.edit()
                .remove("acct_id_" + p)
                .remove("acct_name_" + p)
                .remove("acct_type_" + p)
                .remove("acct_connected_" + p)
                .remove("acct_eligible_" + p)
                .remove("acct_note_" + p)
                .remove("acct_exp_" + p)
                .remove("acct_rtmp_" + p)
                .apply();
    }

    @NonNull
    private String defaultIngestHint(@NonNull StreamingPlatform platform) {
        switch (platform) {
            case FACEBOOK_LIVE:
                return "rtmps://live-api-s.facebook.com:443/rtmp/";
            case INSTAGRAM_LIVE:
                return "rtmps://live-upload.instagram.com:443/rtmp/";
            case CUSTOM_RTMP:
            default:
                return "";
        }
    }
}
