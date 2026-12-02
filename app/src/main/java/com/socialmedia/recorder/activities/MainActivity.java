package com.socialmedia.recorder.activities;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.appcompat.app.AppCompatActivity;

import com.socialmedia.recorder.R;

/**
 * Splash Activity launching cleanly into DashboardActivity without auto-starting screen capture.
 */
public class MainActivity extends AppCompatActivity {
    private static final long SPLASH_DELAY_MS = 700L;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            startActivity(new Intent(MainActivity.this, DashboardActivity.class));
            finish();
        }, SPLASH_DELAY_MS);
    }
}
