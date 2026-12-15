package com.example.screenrecorder.service;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.example.screenrecorder.MainActivity;
import com.example.screenrecorder.R;
import com.example.screenrecorder.SocialAccountsActivity;
import com.example.screenrecorder.recorder.AudioCaptureEncoder;
import com.example.screenrecorder.recorder.MediaMuxerWrapper;
import com.example.screenrecorder.recorder.RtmpLiveStreamer;
import com.example.screenrecorder.recorder.VideoCaptureEncoder;
import com.example.screenrecorder.settings.WatermarkSettings;
import com.example.screenrecorder.social.SocialAccount;
import com.example.screenrecorder.social.SocialAccountManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Foreground service managing {@link MediaProjection}, screen + audio capture with
 * burned-in custom watermark, and the floating Stop overlay button.
 */
public class ScreenRecordService extends Service {

    private static final String TAG = "ScreenRecordService";
    private static final String CHANNEL_ID = "screen_record_channel";
    private static final int NOTIFICATION_ID = 1001;

    public static final String ACTION_START = "com.example.screenrecorder.ACTION_START";
    public static final String ACTION_STOP = "com.example.screenrecorder.ACTION_STOP";
    public static final String ACTION_PAUSE_RESUME = "com.example.screenrecorder.ACTION_PAUSE_RESUME";
    public static final String ACTION_SCREENSHOT = "com.example.screenrecorder.ACTION_SCREENSHOT";
    public static final String ACTION_TOGGLE_LIVE = "com.example.screenrecorder.ACTION_TOGGLE_LIVE";
    public static final String ACTION_STATE_CHANGED = "com.example.screenrecorder.ACTION_STATE_CHANGED";
    public static final String EXTRA_RESULT_CODE = "extra_result_code";
    public static final String EXTRA_RESULT_DATA = "extra_result_data";
    public static final String EXTRA_IS_RECORDING = "extra_is_recording";
    public static final String EXTRA_IS_PAUSED = "extra_is_paused";
    public static final String EXTRA_IS_LIVE = "extra_is_live";

    private static volatile boolean isRecording = false;
    private static volatile boolean isPaused = false;
    private static volatile boolean isLive = false;

    private MediaProjection mediaProjection;
    private MediaMuxerWrapper muxerWrapper;
    private VideoCaptureEncoder videoEncoder;
    private AudioCaptureEncoder audioEncoder;
    private final List<RtmpLiveStreamer> activeLiveStreamers = new ArrayList<>();
    private FloatingOverlayManager overlayManager;
    private File tempOutputFile;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public static boolean isRecording() {
        return isRecording;
    }

    public static boolean isPaused() {
        return isPaused;
    }

    public static boolean isLive() {
        return isLive;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        overlayManager = new FloatingOverlayManager(this, new FloatingOverlayManager.OverlayActionListener() {
            @Override
            public void onLiveClicked() {
                toggleLiveStream();
            }

            @Override
            public void onScreenshotClicked() {
                takeScreenshotDuringRecording();
            }

            @Override
            public void onPauseResumeClicked() {
                togglePauseResume();
            }

            @Override
            public void onStopClicked() {
                stopRecordingAndService();
            }
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopRecordingAndService();
            return START_NOT_STICKY;
        }
        if (ACTION_PAUSE_RESUME.equals(action) && isRecording) {
            togglePauseResume();
            return START_NOT_STICKY;
        }
        if (ACTION_SCREENSHOT.equals(action) && isRecording) {
            takeScreenshotDuringRecording();
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE_LIVE.equals(action) && isRecording) {
            toggleLiveStream();
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(action) && !isRecording) {
            int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
            Intent resultData = intent.getParcelableExtra(EXTRA_RESULT_DATA);
            if (resultCode == Activity.RESULT_OK && resultData != null) {
                startForegroundWithType();
                startRecording(resultCode, resultData);
            } else {
                stopSelf();
            }
        }
        return START_NOT_STICKY;
    }

    private void startForegroundWithType() {
        Notification notification = buildNotification();
        WatermarkSettings settings = new WatermarkSettings(this);
        boolean usesAudio = settings.getAudioMode() != WatermarkSettings.AUDIO_NONE;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            int serviceType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            if (usesAudio) {
                serviceType |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            }
            startForeground(NOTIFICATION_ID, notification, serviceType);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void startRecording(int resultCode, Intent resultData) {
        try {
            MediaProjectionManager mpm =
                    (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            mediaProjection = mpm.getMediaProjection(resultCode, resultData);
            if (mediaProjection == null) {
                stopRecordingAndService();
                return;
            }

            mediaProjection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    mainHandler.post(() -> stopRecordingAndService());
                }
            }, mainHandler);

            WatermarkSettings settings = new WatermarkSettings(this);
            int[] dims = computeTargetResolution(settings.getVideoQuality());
            int width = dims[0];
            int height = dims[1];
            int densityDpi = dims[2];

            String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            File cacheDir = new File(getCacheDir(), "recordings");
            if (!cacheDir.exists()) {
                cacheDir.mkdirs();
            }
            tempOutputFile = new File(cacheDir, "ScreenRec_" + timestamp + ".mp4");

            int audioMode = settings.getAudioMode();
            boolean hasAudio = audioMode != WatermarkSettings.AUDIO_NONE;
            long startTimeNs = System.nanoTime();

            muxerWrapper = new MediaMuxerWrapper(tempOutputFile.getAbsolutePath(), hasAudio);
            videoEncoder = new VideoCaptureEncoder(
                    width, height, densityDpi,
                    30, 8_000_000,
                    mediaProjection, muxerWrapper, settings, startTimeNs
            );
            videoEncoder.start();

            if (hasAudio) {
                audioEncoder = new AudioCaptureEncoder(
                        audioMode, mediaProjection, muxerWrapper, startTimeNs, settings.isCreatorTransformEnabled());
                audioEncoder.start();
            }

            isRecording = true;
            isPaused = false;
            broadcastState(true);

            if (Settings.canDrawOverlays(this)) {
                overlayManager.show();
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to start recording", e);
            Toast.makeText(this, getString(R.string.error_start_recording), Toast.LENGTH_LONG).show();
            stopRecordingAndService();
        }
    }

    private int[] computeTargetResolution(int quality) {
        WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        DisplayMetrics metrics = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(metrics);

        int rawW = metrics.widthPixels;
        int rawH = metrics.heightPixels;
        int maxShortSide = (quality == WatermarkSettings.QUALITY_720P) ? 720 : 1080;

        int shortSide = Math.min(rawW, rawH);
        float scale = (shortSide > maxShortSide) ? (maxShortSide / (float) shortSide) : 1.0f;

        int targetW = Math.round(rawW * scale);
        int targetH = Math.round(rawH * scale);
        targetW = Math.max(16, (targetW / 16) * 16);
        targetH = Math.max(16, (targetH / 16) * 16);

        return new int[]{targetW, targetH, metrics.densityDpi};
    }

    private void takeScreenshotDuringRecording() {
        if (!isRecording || videoEncoder == null) {
            return;
        }
        videoEncoder.captureScreenshot(bitmap -> {
            if (bitmap == null) {
                mainHandler.post(() -> Toast.makeText(
                        getApplicationContext(),
                        R.string.error_save_screenshot,
                        Toast.LENGTH_SHORT
                ).show());
                return;
            }
            new Thread(() -> {
                boolean saved = saveScreenshotToMediaStore(bitmap);
                bitmap.recycle();
                mainHandler.post(() -> {
                    Toast.makeText(
                            getApplicationContext(),
                            saved ? R.string.screenshot_saved : R.string.error_save_screenshot,
                            Toast.LENGTH_SHORT
                    ).show();
                    if (saved) {
                        broadcastState(isRecording);
                    }
                });
            }, "SaveScreenshotThread").start();
        });
    }

    private boolean saveScreenshotToMediaStore(Bitmap bitmap) {
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        ContentResolver resolver = getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, "ScreenShot_" + timestamp + ".png");
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ScreenRecorder");
        values.put(MediaStore.Images.Media.IS_PENDING, 1);

        Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) {
            return false;
        }
        try (OutputStream out = resolver.openOutputStream(uri)) {
            if (out == null) {
                return false;
            }
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING, 0);
            resolver.update(uri, values, null, null);
            return true;
        } catch (IOException e) {
            Log.e(TAG, "Failed saving screenshot", e);
            return false;
        }
    }

    private void togglePauseResume() {
        if (!isRecording) {
            return;
        }
        isPaused = !isPaused;
        if (videoEncoder != null) {
            videoEncoder.setPaused(isPaused);
        }
        if (audioEncoder != null) {
            audioEncoder.setPaused(isPaused);
        }
        mainHandler.post(() -> {
            if (overlayManager != null) {
                overlayManager.setPaused(isPaused);
            }
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.notify(NOTIFICATION_ID, buildNotification());
            }
            broadcastState(isRecording);
        });
    }

    public void stopRecordingAndService() {
        if (!isRecording && mediaProjection == null) {
            stopSelf();
            return;
        }
        isRecording = false;
        isPaused = false;
        stopLiveStreamInternal();
        mainHandler.post(() -> {
            if (overlayManager != null) {
                overlayManager.hide();
            }
        });

        new Thread(() -> {
            try {
                if (videoEncoder != null) {
                    videoEncoder.stop();
                    videoEncoder = null;
                }
                if (audioEncoder != null) {
                    audioEncoder.stop();
                    audioEncoder = null;
                }
                if (muxerWrapper != null) {
                    muxerWrapper.forceStop();
                    muxerWrapper = null;
                }
                if (mediaProjection != null) {
                    mediaProjection.stop();
                    mediaProjection = null;
                }
                boolean saved = saveToMediaStore(tempOutputFile);
                mainHandler.post(() -> {
                    Toast.makeText(
                            getApplicationContext(),
                            saved ? getString(R.string.recording_saved) : getString(R.string.error_save_recording),
                            Toast.LENGTH_SHORT
                    ).show();
                    broadcastState(false);
                    stopForeground(STOP_FOREGROUND_REMOVE);
                    stopSelf();
                });
            } catch (Exception e) {
                Log.e(TAG, "Error stopping recording", e);
                mainHandler.post(() -> {
                    broadcastState(false);
                    stopForeground(STOP_FOREGROUND_REMOVE);
                    stopSelf();
                });
            }
        }, "StopRecordingThread").start();
    }

    private boolean saveToMediaStore(File sourceFile) {
        if (sourceFile == null || !sourceFile.exists() || sourceFile.length() == 0) {
            return false;
        }
        ContentResolver resolver = getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, sourceFile.getName());
        values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ScreenRecorder");
        values.put(MediaStore.Video.Media.IS_PENDING, 1);

        Uri uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) {
            return false;
        }
        try (FileInputStream in = new FileInputStream(sourceFile);
             OutputStream out = resolver.openOutputStream(uri)) {
            if (out == null) {
                return false;
            }
            byte[] buf = new byte[16384];
            int len;
            while ((len = in.read(buf)) != -1) {
                out.write(buf, 0, len);
            }
            values.clear();
            values.put(MediaStore.Video.Media.IS_PENDING, 0);
            resolver.update(uri, values, null, null);
            sourceFile.delete();
            return true;
        } catch (IOException e) {
            Log.e(TAG, "Failed saving to MediaStore", e);
            return false;
        }
    }

    private void toggleLiveStream() {
        if (!isRecording || muxerWrapper == null) {
            return;
        }
        if (isLive && !activeLiveStreamers.isEmpty()) {
            stopLiveStreamInternal();
            mainHandler.post(() -> {
                if (overlayManager != null) {
                    overlayManager.setLiveState(false);
                }
                Toast.makeText(getApplicationContext(), R.string.live_stopped_toast, Toast.LENGTH_SHORT).show();
                broadcastState(isRecording);
            });
            return;
        }

        SocialAccountManager accountManager = new SocialAccountManager(this);
        List<SocialAccount> targets = accountManager.getLiveStreamAccounts();
        if (targets.isEmpty()) {
            mainHandler.post(() -> {
                Toast.makeText(
                        getApplicationContext(),
                        accountManager.getAccountCount() > 0
                                ? R.string.add_stream_key_for_live
                                : R.string.connect_social_account_first,
                        Toast.LENGTH_LONG
                ).show();
                Intent intent = new Intent(this, SocialAccountsActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
            });
            return;
        }

        synchronized (activeLiveStreamers) {
            activeLiveStreamers.clear();
        }
        for (SocialAccount target : targets) {
            final RtmpLiveStreamer[] holder = new RtmpLiveStreamer[1];
            RtmpLiveStreamer streamer = new RtmpLiveStreamer(target, new RtmpLiveStreamer.LiveStreamListener() {
                @Override
                public void onConnecting(SocialAccount account) {
                    mainHandler.post(() -> Toast.makeText(
                            getApplicationContext(),
                            getString(R.string.live_connecting_fmt, account.platform.displayName, account.accountName),
                            Toast.LENGTH_SHORT
                    ).show());
                }

                @Override
                public void onLiveStarted(SocialAccount account) {
                    isLive = true;
                    if (videoEncoder != null) {
                        videoEncoder.requestKeyFrame();
                    }
                    mainHandler.post(() -> {
                        if (overlayManager != null) {
                            overlayManager.setLiveState(true);
                        }
                        Toast.makeText(
                                getApplicationContext(),
                                getString(R.string.live_started_fmt, account.platform.displayName, account.accountName),
                                Toast.LENGTH_SHORT
                        ).show();
                        broadcastState(isRecording);
                    });
                }

                @Override
                public void onLiveStopped() {
                    if (muxerWrapper != null && holder[0] != null) {
                        muxerWrapper.removeLiveStreamer(holder[0]);
                    }
                    synchronized (activeLiveStreamers) {
                        activeLiveStreamers.remove(holder[0]);
                        if (activeLiveStreamers.isEmpty()) {
                            isLive = false;
                        }
                    }
                    mainHandler.post(() -> {
                        if (!isLive && overlayManager != null) {
                            overlayManager.setLiveState(false);
                        }
                        broadcastState(isRecording);
                    });
                }

                @Override
                public void onLiveError(String message) {
                    if (muxerWrapper != null && holder[0] != null) {
                        muxerWrapper.removeLiveStreamer(holder[0]);
                    }
                    synchronized (activeLiveStreamers) {
                        activeLiveStreamers.remove(holder[0]);
                        if (activeLiveStreamers.isEmpty()) {
                            isLive = false;
                        }
                    }
                    mainHandler.post(() -> {
                        if (!isLive && overlayManager != null) {
                            overlayManager.setLiveState(false);
                        }
                        Toast.makeText(
                                getApplicationContext(),
                                target.platform.displayName + ": " + getString(R.string.live_error_fmt, message),
                                Toast.LENGTH_LONG
                        ).show();
                        broadcastState(isRecording);
                    });
                }
            });
            holder[0] = streamer;
            synchronized (activeLiveStreamers) {
                activeLiveStreamers.add(streamer);
            }
            muxerWrapper.addLiveStreamer(streamer);
            streamer.start();
        }
    }

    private void stopLiveStreamInternal() {
        isLive = false;
        if (muxerWrapper != null) {
            muxerWrapper.clearLiveStreamers();
        }
        synchronized (activeLiveStreamers) {
            for (RtmpLiveStreamer streamer : activeLiveStreamers) {
                streamer.stop();
            }
            activeLiveStreamers.clear();
        }
    }

    private void broadcastState(boolean recording) {
        Intent intent = new Intent(ACTION_STATE_CHANGED);
        intent.setPackage(getPackageName());
        intent.putExtra(EXTRA_IS_RECORDING, recording);
        intent.putExtra(EXTRA_IS_PAUSED, isPaused);
        intent.putExtra(EXTRA_IS_LIVE, isLive);
        sendBroadcast(intent);
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPending = PendingIntent.getActivity(
                this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent pauseIntent = new Intent(this, ScreenRecordService.class);
        pauseIntent.setAction(ACTION_PAUSE_RESUME);
        PendingIntent pausePending = PendingIntent.getService(
                this, 2, pauseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent screenshotIntent = new Intent(this, ScreenRecordService.class);
        screenshotIntent.setAction(ACTION_SCREENSHOT);
        PendingIntent screenshotPending = PendingIntent.getService(
                this, 3, screenshotIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Intent stopIntent = new Intent(this, ScreenRecordService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
                this, 1, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(isPaused
                        ? R.string.notification_paused_text
                        : R.string.notification_recording_text))
                .setSmallIcon(R.drawable.ic_record_dot)
                .setOngoing(true)
                .setContentIntent(openPending)
                .addAction(R.drawable.ic_screenshot, getString(R.string.screenshot), screenshotPending)
                .addAction(
                        isPaused ? R.drawable.ic_play : R.drawable.ic_pause,
                        getString(isPaused ? R.string.resume_recording : R.string.pause_recording),
                        pausePending
                )
                .addAction(R.drawable.ic_stop, getString(R.string.stop_recording), stopPending)
                .build();
    }

    private void createNotificationChannel() {
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
        );
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.createNotificationChannel(channel);
        }
    }

    @Override
    public void onDestroy() {
        if (overlayManager != null) {
            overlayManager.hide();
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
