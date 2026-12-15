package com.example.screenrecorder.service;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.TextView;

import com.example.screenrecorder.R;

import java.util.Locale;

/**
 * Displays a draggable floating pill overlay with a live timer and Stop button
 * while the screen is being recorded.
 */
public class FloatingOverlayManager {

    public interface OverlayActionListener {
        void onLiveClicked();
        void onScreenshotClicked();
        void onPauseResumeClicked();
        void onStopClicked();
    }

    private final Context context;
    private final WindowManager windowManager;
    private final OverlayActionListener actionListener;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private View overlayView;
    private TextView timerText;
    private TextView btnLive;
    private ImageButton btnPause;
    private WindowManager.LayoutParams layoutParams;
    private long startTimeMs;
    private long pauseStartMs;
    private long totalPausedMs;
    private boolean paused = false;
    private boolean showing = false;

    private final Runnable timerRunnable = new Runnable() {
        @Override
        public void run() {
            if (!showing || timerText == null) {
                return;
            }
            if (!paused) {
                long elapsedSec = Math.max(0L, (System.currentTimeMillis() - startTimeMs - totalPausedMs) / 1000L);
                long mins = elapsedSec / 60L;
                long secs = elapsedSec % 60L;
                timerText.setText(String.format(Locale.US, "%02d:%02d", mins, secs));
            }
            handler.postDelayed(this, 500L);
        }
    };

    public FloatingOverlayManager(Context context, OverlayActionListener actionListener) {
        this.context = context.getApplicationContext();
        this.windowManager = (WindowManager) this.context.getSystemService(Context.WINDOW_SERVICE);
        this.actionListener = actionListener;
    }

    @SuppressLint("ClickableViewAccessibility")
    public void show() {
        if (showing) {
            return;
        }
        overlayView = LayoutInflater.from(context).inflate(R.layout.overlay_recording, null);
        timerText = overlayView.findViewById(R.id.tvOverlayTimer);
        btnLive = overlayView.findViewById(R.id.btnOverlayLive);
        ImageButton btnScreenshot = overlayView.findViewById(R.id.btnOverlayScreenshot);
        btnPause = overlayView.findViewById(R.id.btnOverlayPause);
        ImageButton btnStop = overlayView.findViewById(R.id.btnOverlayStop);

        layoutParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
        );
        layoutParams.gravity = Gravity.TOP | Gravity.START;
        layoutParams.x = 12;
        layoutParams.y = 24;

        btnLive.setOnClickListener(v -> {
            if (actionListener != null) {
                actionListener.onLiveClicked();
            }
        });

        btnScreenshot.setOnClickListener(v -> {
            if (actionListener != null) {
                actionListener.onScreenshotClicked();
            }
        });

        btnPause.setOnClickListener(v -> {
            if (actionListener != null) {
                actionListener.onPauseResumeClicked();
            }
        });

        btnStop.setOnClickListener(v -> {
            if (actionListener != null) {
                actionListener.onStopClicked();
            }
        });

        overlayView.setOnTouchListener(new View.OnTouchListener() {
            private int initialX;
            private int initialY;
            private float initialTouchX;
            private float initialTouchY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = layoutParams.x;
                        initialY = layoutParams.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        layoutParams.x = initialX + (int) (event.getRawX() - initialTouchX);
                        layoutParams.y = initialY + (int) (event.getRawY() - initialTouchY);
                        if (showing && overlayView != null) {
                            windowManager.updateViewLayout(overlayView, layoutParams);
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        windowManager.addView(overlayView, layoutParams);
        showing = true;
        paused = false;
        totalPausedMs = 0L;
        pauseStartMs = 0L;
        startTimeMs = System.currentTimeMillis();
        handler.post(timerRunnable);
    }

    public void setLiveState(boolean isLive) {
        if (btnLive != null) {
            btnLive.setBackgroundResource(isLive
                    ? R.drawable.bg_live_pill_on : R.drawable.bg_live_pill_off);
            btnLive.setText(isLive ? R.string.live_on_short : R.string.live_short);
        }
    }

    public void setPaused(boolean isPaused) {
        if (isPaused && !paused) {
            paused = true;
            pauseStartMs = System.currentTimeMillis();
        } else if (!isPaused && paused) {
            totalPausedMs += Math.max(0L, System.currentTimeMillis() - pauseStartMs);
            paused = false;
        }
        if (btnPause != null) {
            btnPause.setImageResource(paused ? R.drawable.ic_play : R.drawable.ic_pause);
            btnPause.setContentDescription(context.getString(
                    paused ? R.string.resume_recording : R.string.pause_recording));
        }
    }

    public void hide() {
        handler.removeCallbacks(timerRunnable);
        if (showing && overlayView != null) {
            try {
                windowManager.removeView(overlayView);
            } catch (Exception ignored) {
            }
            overlayView = null;
            timerText = null;
            btnLive = null;
            btnPause = null;
        }
        paused = false;
        showing = false;
    }
}
