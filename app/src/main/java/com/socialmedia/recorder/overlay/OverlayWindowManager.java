package com.socialmedia.recorder.overlay;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.socialmedia.recorder.repositories.SettingsRepository;
import com.socialmedia.recorder.utils.DeviceCapabilityHelper;
import com.socialmedia.recorder.utils.PermissionManager;

/**
 * Low-level WindowManager overlay host supporting dragging, resizing, rotation clamping,
 * and persisting user coordinates in SettingsRepository.
 */
public class OverlayWindowManager {
    private final Context appContext;
    private final WindowManager windowManager;
    private final SettingsRepository settingsRepository;

    @Nullable
    private View overlayView;
    @Nullable
    private WindowManager.LayoutParams layoutParams;

    public OverlayWindowManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.windowManager = (WindowManager) appContext.getSystemService(Context.WINDOW_SERVICE);
        this.settingsRepository = SettingsRepository.getInstance(appContext);
    }

    public boolean show(@NonNull View view) {
        if (!PermissionManager.canDrawOverlays(appContext) || windowManager == null) {
            return false;
        }
        dismiss();

        int overlayType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        layoutParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        layoutParams.gravity = Gravity.TOP | Gravity.START;
        layoutParams.x = settingsRepository.getSettings().getOverlayX();
        layoutParams.y = settingsRepository.getSettings().getOverlayY();

        clampToScreenBounds();

        try {
            this.overlayView = view;
            windowManager.addView(view, layoutParams);
            return true;
        } catch (Exception e) {
            this.overlayView = null;
            this.layoutParams = null;
            return false;
        }
    }

    public void attachDragHandler(@NonNull View dragTarget) {
        final int touchSlop = ViewConfiguration.get(appContext).getScaledTouchSlop();
        dragTarget.setOnTouchListener(new View.OnTouchListener() {
            private int initialX;
            private int initialY;
            private float initialTouchX;
            private float initialTouchY;
            private boolean dragging = false;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (layoutParams == null || overlayView == null || windowManager == null) {
                    return false;
                }
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        initialX = layoutParams.x;
                        initialY = layoutParams.y;
                        initialTouchX = event.getRawX();
                        initialTouchY = event.getRawY();
                        dragging = false;
                        return true;

                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - initialTouchX;
                        float dy = event.getRawY() - initialTouchY;
                        if (!dragging && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            dragging = true;
                        }
                        if (dragging) {
                            layoutParams.x = Math.round(initialX + dx);
                            layoutParams.y = Math.round(initialY + dy);
                            clampToScreenBounds();
                            updateViewLayoutSafe();
                        }
                        return true;

                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (dragging) {
                            settingsRepository.saveOverlayPosition(layoutParams.x, layoutParams.y);
                        } else {
                            v.performClick();
                        }
                        return true;

                    default:
                        return false;
                }
            }
        });
    }

    public void handleScreenRotation() {
        if (layoutParams == null || overlayView == null) {
            return;
        }
        clampToScreenBounds();
        updateViewLayoutSafe();
    }

    public void updateLayout() {
        updateViewLayoutSafe();
    }

    private void clampToScreenBounds() {
        if (layoutParams == null) return;
        int[] display = DeviceCapabilityHelper.getDisplayMetricsPx(appContext);
        int maxX = Math.max(0, display[0] - 120);
        int maxY = Math.max(0, display[1] - 120);
        layoutParams.x = Math.max(0, Math.min(maxX, layoutParams.x));
        layoutParams.y = Math.max(48, Math.min(maxY, layoutParams.y));
    }

    private void updateViewLayoutSafe() {
        if (windowManager != null && overlayView != null && layoutParams != null) {
            try {
                windowManager.updateViewLayout(overlayView, layoutParams);
            } catch (Exception ignored) {
            }
        }
    }

    public void dismiss() {
        if (windowManager != null && overlayView != null) {
            try {
                windowManager.removeView(overlayView);
            } catch (Exception ignored) {
            }
        }
        overlayView = null;
        layoutParams = null;
    }

    public boolean isShowing() {
        return overlayView != null;
    }
}
