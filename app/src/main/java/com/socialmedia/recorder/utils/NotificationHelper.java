package com.socialmedia.recorder.utils;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;

import com.socialmedia.recorder.R;
import com.socialmedia.recorder.activities.DashboardActivity;
import com.socialmedia.recorder.services.RecordingForegroundService;

/**
 * Manages foreground service notification channels and persistent live broadcast status notifications.
 */
public final class NotificationHelper {
    public static final String CHANNEL_CAPTURE = "smr_capture_channel";
    public static final String CHANNEL_STREAMING = "smr_streaming_channel";
    public static final String CHANNEL_OVERLAY = "smr_overlay_channel";

    public static final int NOTIFICATION_ID_CAPTURE = 1001;
    public static final int NOTIFICATION_ID_STREAMING = 1002;
    public static final int NOTIFICATION_ID_OVERLAY = 1003;

    private NotificationHelper() {
    }

    public static void ensureChannels(@NonNull Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager == null) {
                return;
            }
            NotificationChannel captureChannel = new NotificationChannel(
                    CHANNEL_CAPTURE,
                    "Screen & Internal Audio Capture",
                    NotificationManager.IMPORTANCE_LOW);
            captureChannel.setDescription("Shown while authorized screen and internal audio capture is active.");

            NotificationChannel streamingChannel = new NotificationChannel(
                    CHANNEL_STREAMING,
                    "Live Broadcast Transport",
                    NotificationManager.IMPORTANCE_LOW);
            streamingChannel.setDescription("Shown while real-time RTMP/RTMPS broadcast transport is active.");

            NotificationChannel overlayChannel = new NotificationChannel(
                    CHANNEL_OVERLAY,
                    "Floating Broadcast Controller",
                    NotificationManager.IMPORTANCE_MIN);
            overlayChannel.setDescription("Keeps the draggable floating stream controller responsive.");

            manager.createNotificationChannel(captureChannel);
            manager.createNotificationChannel(streamingChannel);
            manager.createNotificationChannel(overlayChannel);
        }
    }

    @NonNull
    public static Notification buildCaptureNotification(@NonNull Context context, @NonNull String statusText) {
        ensureChannels(context);
        PendingIntent openApp = PendingIntent.getActivity(
                context,
                1,
                new Intent(context, DashboardActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(context, RecordingForegroundService.class);
        stopIntent.setAction(RecordingForegroundService.ACTION_STOP_CAPTURE);
        PendingIntent stopPending = PendingIntent.getService(
                context,
                2,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(context, CHANNEL_CAPTURE)
                .setSmallIcon(R.drawable.ic_broadcast)
                .setContentTitle("Social Media Recorder • Stream Active")
                .setContentText(statusText)
                .setOngoing(true)
                .setContentIntent(openApp)
                .addAction(R.drawable.ic_stop, "Stop Stream", stopPending)
                .build();
    }

    @NonNull
    public static Notification buildStreamingNotification(@NonNull Context context, @NonNull String contentText) {
        ensureChannels(context);
        PendingIntent openApp = PendingIntent.getActivity(
                context,
                3,
                new Intent(context, DashboardActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(context, CHANNEL_STREAMING)
                .setSmallIcon(R.drawable.ic_broadcast)
                .setContentTitle("Live Streaming Engine")
                .setContentText(contentText)
                .setOngoing(true)
                .setContentIntent(openApp)
                .build();
    }

    @NonNull
    public static Notification buildOverlayNotification(@NonNull Context context) {
        ensureChannels(context);
        PendingIntent openApp = PendingIntent.getActivity(
                context,
                4,
                new Intent(context, DashboardActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(context, CHANNEL_OVERLAY)
                .setSmallIcon(R.drawable.ic_overlay)
                .setContentTitle("Floating Broadcast Controller")
                .setContentText("Tap to open Social Media Recorder")
                .setOngoing(true)
                .setContentIntent(openApp)
                .build();
    }
}
