package com.socialmedia.recorder.activities;

import android.os.Bundle;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.socialmedia.recorder.BuildConfig;
import com.socialmedia.recorder.R;

/**
 * Explains Privacy Policy, Stream-Only Guarantee, Internal Audio Compliance, and Official OAuth Usage.
 */
public class PrivacyAboutActivity extends AppCompatActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_privacy_about);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material);
        toolbar.setNavigationOnClickListener(v -> finish());

        TextView tvContent = findViewById(R.id.tv_privacy_content);
        String body = "Social Media Recorder v" + BuildConfig.VERSION_NAME + "\n\n"
                + "1. Stream-Only Architecture (Zero Local Recording)\n"
                + "• Captured screen frames and supported internal playback audio are encoded in memory (H.264 + AAC-LC) and streamed in real time over RTMP/RTMPS.\n"
                + "• No local MP4 files, screenshots, or audio recordings are written to device storage.\n\n"
                + "2. Internal Device Audio Only (Microphone Disabled)\n"
                + "• Uses Android's AudioPlaybackCapture API tied to your MediaProjection session.\n"
                + "• RECORD_AUDIO permission is intentionally omitted; room/ambient sound is never captured.\n"
                + "• Respects FLAG_SECURE windows, DRM, and apps that disallow playback audio capture.\n\n"
                + "3. Official Platform Compliance & Security\n"
                + "• Supports official Meta OAuth 2.0 browser authentication and official Facebook/Instagram Live Producer RTMPS workflows.\n"
                + "• Never asks for or stores Facebook/Instagram passwords.\n"
                + "• Stream keys and OAuth tokens are encrypted using Android Keystore (AES-256-GCM) and are never logged.\n\n"
                + "4. SQLite Session History\n"
                + "• Stores lightweight session metadata only (platform, duration, resolution, FPS, bitrate, status) which can be cleared anytime.";
        tvContent.setText(body);
    }
}
