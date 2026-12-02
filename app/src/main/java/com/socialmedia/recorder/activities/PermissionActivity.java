package com.socialmedia.recorder.activities;

import android.Manifest;
import android.os.Build;
import android.os.Bundle;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.socialmedia.recorder.R;
import com.socialmedia.recorder.utils.PermissionManager;

/**
 * Interactive Permission Management screen for Overlay & Notifications.
 */
public class PermissionActivity extends AppCompatActivity {
    private TextView tvOverlayStatus;
    private TextView tvNotificationStatus;
    private MaterialButton btnOverlay;
    private MaterialButton btnNotification;

    private final ActivityResultLauncher<String> notificationLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> refreshStatuses());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_permission);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material);
        toolbar.setNavigationOnClickListener(v -> finish());

        tvOverlayStatus = findViewById(R.id.tv_perm_overlay_status);
        tvNotificationStatus = findViewById(R.id.tv_perm_notification_status);
        btnOverlay = findViewById(R.id.btn_perm_overlay);
        btnNotification = findViewById(R.id.btn_perm_notification);

        btnOverlay.setOnClickListener(v ->
                startActivity(PermissionManager.buildOverlayPermissionIntent(this)));

        btnNotification.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && !PermissionManager.hasNotificationPermission(this)) {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            } else {
                startActivity(PermissionManager.buildAppNotificationSettingsIntent(this));
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatuses();
    }

    private void refreshStatuses() {
        boolean overlayOk = PermissionManager.canDrawOverlays(this);
        tvOverlayStatus.setText(overlayOk
                ? "Granted — Floating controller can display over Facebook, Instagram, and other apps."
                : "Not granted — Required to show the draggable floating broadcast controller.");
        tvOverlayStatus.setTextColor(ContextCompat.getColor(
                this, overlayOk ? R.color.status_ok : R.color.status_warning));
        btnOverlay.setText(overlayOk ? "Manage Overlay Permission" : "Grant Overlay Permission");

        boolean notifOk = PermissionManager.hasNotificationPermission(this);
        tvNotificationStatus.setText(notifOk
                ? "Granted — Live broadcast foreground indicator enabled."
                : "Not granted — Required on Android 13+ for foreground capture notifications.");
        tvNotificationStatus.setTextColor(ContextCompat.getColor(
                this, notifOk ? R.color.status_ok : R.color.status_warning));
        btnNotification.setText(notifOk ? "Notification Settings" : "Enable Notifications");
    }
}
