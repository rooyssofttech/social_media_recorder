package com.socialmedia.recorder.services;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.Observer;

import com.socialmedia.recorder.models.StreamingTelemetry;
import com.socialmedia.recorder.overlay.FloatingOverlayController;
import com.socialmedia.recorder.repositories.StreamingStateRepository;
import com.socialmedia.recorder.utils.NotificationHelper;
import com.socialmedia.recorder.utils.PermissionManager;

/**
 * Foreground Service managing WindowManager floating controller lifecycle over external social apps.
 */
public class FloatingOverlayService extends Service {
    public static final String ACTION_SHOW_OVERLAY = "com.socialmedia.recorder.action.SHOW_OVERLAY";
    public static final String ACTION_HIDE_OVERLAY = "com.socialmedia.recorder.action.HIDE_OVERLAY";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private FloatingOverlayController overlayController;
    private StreamingStateRepository stateRepository;
    private Observer<StreamingTelemetry> telemetryObserver;

    @Override
    public void onCreate() {
        super.onCreate();
        overlayController = new FloatingOverlayController(this);
        stateRepository = StreamingStateRepository.getInstance(this);
        telemetryObserver = telemetry -> mainHandler.post(() -> {
            if (overlayController != null && overlayController.isShowing() && telemetry != null) {
                overlayController.renderTelemetry(telemetry);
            }
        });
        stateRepository.getTelemetryLiveData().observeForever(telemetryObserver);
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        startForegroundCompat();
        String action = intent != null ? intent.getAction() : ACTION_SHOW_OVERLAY;

        if (ACTION_HIDE_OVERLAY.equals(action)) {
            if (overlayController != null) {
                overlayController.dismiss();
            }
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (!PermissionManager.canDrawOverlays(this)) {
            stateRepository.appendEvent("Overlay permission not granted; floating controller hidden.");
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (overlayController != null) {
            overlayController.show();
        }
        return START_STICKY;
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (overlayController != null) {
            overlayController.onConfigurationChanged();
        }
    }

    @Override
    public void onDestroy() {
        if (telemetryObserver != null && stateRepository != null) {
            stateRepository.getTelemetryLiveData().removeObserver(telemetryObserver);
        }
        if (overlayController != null) {
            overlayController.dismiss();
        }
        super.onDestroy();
    }

    private void startForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                    NotificationHelper.NOTIFICATION_ID_OVERLAY,
                    NotificationHelper.buildOverlayNotification(this),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(
                    NotificationHelper.NOTIFICATION_ID_OVERLAY,
                    NotificationHelper.buildOverlayNotification(this));
        }
    }

    public static void showOverlay(@NonNull Context context) {
        if (!PermissionManager.canDrawOverlays(context)) {
            return;
        }
        Intent intent = new Intent(context, FloatingOverlayService.class);
        intent.setAction(ACTION_SHOW_OVERLAY);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    public static void hideOverlay(@NonNull Context context) {
        Intent intent = new Intent(context, FloatingOverlayService.class);
        intent.setAction(ACTION_HIDE_OVERLAY);
        context.startService(intent);
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
