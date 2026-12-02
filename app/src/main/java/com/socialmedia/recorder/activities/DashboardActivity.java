package com.socialmedia.recorder.activities;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.socialmedia.recorder.R;
import com.socialmedia.recorder.fragments.DashboardFragment;
import com.socialmedia.recorder.fragments.PlatformFragment;
import com.socialmedia.recorder.fragments.SettingsFragment;
import com.socialmedia.recorder.recording.ScreenCaptureManager;
import com.socialmedia.recorder.repositories.SettingsRepository;
import com.socialmedia.recorder.services.FloatingOverlayService;
import com.socialmedia.recorder.services.RecordingForegroundService;
import com.socialmedia.recorder.utils.PermissionManager;
import com.socialmedia.recorder.viewmodels.DashboardViewModel;

/**
 * Main container Activity managing Dashboard, Platform Connection, Settings tabs,
 * and fresh per-session MediaProjection consent.
 */
public class DashboardActivity extends AppCompatActivity {
    public static final String EXTRA_TRIGGER_START_STREAM = "extra_trigger_start_stream";

    private DashboardViewModel dashboardViewModel;
    private ScreenCaptureManager screenCaptureManager;
    private BottomNavigationView bottomNav;

    private final ActivityResultLauncher<Intent> mediaProjectionLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    if (SettingsRepository.getInstance(this).getSettings().isOverlayAutoLaunch()
                            && PermissionManager.canDrawOverlays(this)) {
                        FloatingOverlayService.showOverlay(this);
                    }
                    RecordingForegroundService.startWithConsent(this, result.getResultCode(), result.getData());
                } else {
                    dashboardViewModel.setWaitingForPermission(false);
                    Toast.makeText(this, "Screen capture consent denied.", Toast.LENGTH_SHORT).show();
                }
            });

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                // Proceed smoothly even if notifications declined
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_dashboard);

        dashboardViewModel = new ViewModelProvider(this).get(DashboardViewModel.class);
        screenCaptureManager = new ScreenCaptureManager(this);

        bottomNav = findViewById(R.id.bottom_navigation);
        bottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.menu_platforms) {
                switchFragment(new PlatformFragment());
                return true;
            } else if (id == R.id.menu_settings) {
                switchFragment(new SettingsFragment());
                return true;
            } else {
                switchFragment(new DashboardFragment());
                return true;
            }
        });

        if (savedInstanceState == null) {
            switchFragment(new DashboardFragment());
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && !PermissionManager.hasNotificationPermission(this)) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
        }

        handleStartTriggerIntent(getIntent());
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        handleStartTriggerIntent(intent);
    }

    private void handleStartTriggerIntent(Intent intent) {
        if (intent != null && intent.getBooleanExtra(EXTRA_TRIGGER_START_STREAM, false)) {
            intent.removeExtra(EXTRA_TRIGGER_START_STREAM);
            requestStartBroadcastFlow();
        }
    }

    public void requestStartBroadcastFlow() {
        if (!dashboardViewModel.isSelectedDestinationReady()) {
            Toast.makeText(this,
                    "Configure your selected platform's RTMP endpoint & Stream Key in Platforms first.",
                    Toast.LENGTH_LONG).show();
            bottomNav.setSelectedItemId(R.id.menu_platforms);
            return;
        }
        Intent consentIntent = screenCaptureManager.createScreenCaptureConsentIntent();
        if (consentIntent == null) {
            Toast.makeText(this, "MediaProjection service unavailable on this device.", Toast.LENGTH_LONG).show();
            return;
        }
        dashboardViewModel.setWaitingForPermission(true);
        mediaProjectionLauncher.launch(consentIntent);
    }

    private void switchFragment(@NonNull Fragment fragment) {
        getSupportFragmentManager().beginTransaction()
                .replace(R.id.dashboard_fragment_container, fragment)
                .commit();
    }
}
