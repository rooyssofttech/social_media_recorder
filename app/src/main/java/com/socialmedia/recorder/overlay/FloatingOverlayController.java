package com.socialmedia.recorder.overlay;

import android.content.Context;
import android.content.Intent;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import com.socialmedia.recorder.R;
import com.socialmedia.recorder.activities.DashboardActivity;
import com.socialmedia.recorder.models.StreamingTelemetry;
import com.socialmedia.recorder.models.UserSettings;
import com.socialmedia.recorder.repositories.SettingsRepository;
import com.socialmedia.recorder.repositories.StreamingStateRepository;
import com.socialmedia.recorder.services.FloatingOverlayService;
import com.socialmedia.recorder.services.RecordingForegroundService;
import com.socialmedia.recorder.streaming.StreamingStatus;

import java.util.Locale;

/**
 * Coordinates the Floating Broadcast Controller UI:
 * Start / Pause / Resume / Stop / Minimize / Expand / Resize / Close controls + live telemetry readout.
 */
public class FloatingOverlayController {
    private static final float[] SIZE_SCALES = new float[]{0.85f, 1.0f, 1.20f};

    private final Context appContext;
    private final OverlayWindowManager windowManager;
    private final SettingsRepository settingsRepository;
    private final StreamingStateRepository stateRepository;

    private View rootView;
    private LinearLayout expandedContainer;
    private LinearLayout minimizedContainer;
    private View liveDot;
    private View miniLiveDot;
    private TextView tvStatusBadge;
    private TextView tvTimer;
    private TextView tvPlatform;
    private TextView tvNetworkStatus;
    private TextView tvAudioStatus;
    private TextView tvMiniTimer;
    private ImageButton btnStartStop;
    private ImageButton btnPauseResume;
    private ImageButton btnResize;
    private ImageButton btnMinimize;
    private ImageButton btnClose;
    private ImageButton btnExpand;

    private int sizeIndex = 1;

    public FloatingOverlayController(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.windowManager = new OverlayWindowManager(appContext);
        this.settingsRepository = SettingsRepository.getInstance(appContext);
        this.stateRepository = StreamingStateRepository.getInstance(appContext);
    }

    public boolean show() {
        if (windowManager.isShowing()) {
            return true;
        }
        LayoutInflater inflater = LayoutInflater.from(appContext);
        rootView = inflater.inflate(R.layout.view_floating_overlay, null);
        bindViews(rootView);
        applyInitialScaleAndMode();

        boolean shown = windowManager.show(rootView);
        stateRepository.updateTelemetry(stateRepository.getCurrentTelemetry().toBuilder()
                .setOverlayVisible(shown)
                .build());
        if (shown) {
            renderTelemetry(stateRepository.getCurrentTelemetry());
        }
        return shown;
    }

    private void bindViews(@NonNull View root) {
        expandedContainer = root.findViewById(R.id.overlay_expanded_container);
        minimizedContainer = root.findViewById(R.id.overlay_minimized_container);
        View dragHandle = root.findViewById(R.id.overlay_drag_handle);
        liveDot = root.findViewById(R.id.overlay_live_dot);
        miniLiveDot = root.findViewById(R.id.overlay_mini_dot);
        tvStatusBadge = root.findViewById(R.id.overlay_status_text);
        tvTimer = root.findViewById(R.id.overlay_timer_text);
        tvPlatform = root.findViewById(R.id.overlay_platform_text);
        tvNetworkStatus = root.findViewById(R.id.overlay_network_text);
        tvAudioStatus = root.findViewById(R.id.overlay_audio_text);
        tvMiniTimer = root.findViewById(R.id.overlay_mini_timer);

        btnStartStop = root.findViewById(R.id.overlay_btn_start_stop);
        btnPauseResume = root.findViewById(R.id.overlay_btn_pause_resume);
        btnResize = root.findViewById(R.id.overlay_btn_resize);
        btnMinimize = root.findViewById(R.id.overlay_btn_minimize);
        btnClose = root.findViewById(R.id.overlay_btn_close);
        btnExpand = root.findViewById(R.id.overlay_btn_expand);

        windowManager.attachDragHandler(dragHandle);
        windowManager.attachDragHandler(minimizedContainer);

        btnStartStop.setOnClickListener(v -> handleStartOrStop());
        btnPauseResume.setOnClickListener(v -> handlePauseOrResume());
        btnResize.setOnClickListener(v -> cycleOverlaySize());
        btnMinimize.setOnClickListener(v -> setMinimized(true));
        btnExpand.setOnClickListener(v -> setMinimized(false));
        btnClose.setOnClickListener(v -> FloatingOverlayService.hideOverlay(appContext));
    }

    private void applyInitialScaleAndMode() {
        UserSettings s = settingsRepository.getSettings();
        float savedScale = s.getOverlayScale();
        sizeIndex = 1;
        for (int i = 0; i < SIZE_SCALES.length; i++) {
            if (Math.abs(SIZE_SCALES[i] - savedScale) < 0.08f) {
                sizeIndex = i;
                break;
            }
        }
        applyScale(SIZE_SCALES[sizeIndex]);
        setMinimized(s.isOverlayMinimized());
    }

    private void handleStartOrStop() {
        StreamingStatus status = stateRepository.getCurrentTelemetry().getStatus();
        if (status.isStreamingOrStarting()) {
            RecordingForegroundService.stopCapture(appContext);
        } else {
            // Request user-authorized MediaProjection consent cleanly via DashboardActivity
            Intent startPrompt = new Intent(appContext, DashboardActivity.class);
            startPrompt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startPrompt.putExtra(DashboardActivity.EXTRA_TRIGGER_START_STREAM, true);
            appContext.startActivity(startPrompt);
        }
    }

    private void handlePauseOrResume() {
        StreamingTelemetry telemetry = stateRepository.getCurrentTelemetry();
        if (!telemetry.getStatus().isStreamingOrStarting()) {
            return;
        }
        if (telemetry.isPaused()) {
            RecordingForegroundService.resumeCapture(appContext);
        } else {
            RecordingForegroundService.pauseCapture(appContext);
        }
    }

    private void cycleOverlaySize() {
        sizeIndex = (sizeIndex + 1) % SIZE_SCALES.length;
        float scale = SIZE_SCALES[sizeIndex];
        applyScale(scale);
        settingsRepository.saveOverlayScale(scale);
        windowManager.updateLayout();
    }

    private void applyScale(float scale) {
        if (rootView != null) {
            rootView.setPivotX(0f);
            rootView.setPivotY(0f);
            rootView.setScaleX(scale);
            rootView.setScaleY(scale);
        }
    }

    private void setMinimized(boolean minimized) {
        if (expandedContainer != null && minimizedContainer != null) {
            expandedContainer.setVisibility(minimized ? View.GONE : View.VISIBLE);
            minimizedContainer.setVisibility(minimized ? View.VISIBLE : View.GONE);
            settingsRepository.saveOverlayMinimized(minimized);
            windowManager.updateLayout();
        }
    }

    public void renderTelemetry(@NonNull StreamingTelemetry telemetry) {
        if (rootView == null) {
            return;
        }
        StreamingStatus status = telemetry.getStatus();
        boolean isLive = status == StreamingStatus.LIVE && !telemetry.isPaused();
        boolean activeSession = status.isStreamingOrStarting();

        String statusLabel = telemetry.isPaused() ? "PAUSED" : status.getLabel().toUpperCase(Locale.US);
        tvStatusBadge.setText(statusLabel);

        int dotDrawable = isLive
                ? R.drawable.bg_status_dot_live
                : (activeSession ? R.drawable.bg_status_dot_connecting : R.drawable.bg_status_dot_idle);
        liveDot.setBackgroundResource(dotDrawable);
        miniLiveDot.setBackgroundResource(dotDrawable);

        String formattedTime = formatDuration(telemetry.getDurationSeconds());
        tvTimer.setText(formattedTime);
        tvMiniTimer.setText(isLive ? ("LIVE " + formattedTime) : status.getLabel());
        tvPlatform.setText(telemetry.getPlatform().getDisplayName());
        tvNetworkStatus.setText("Net: " + telemetry.getNetworkLabel());
        tvNetworkStatus.setTextColor(ContextCompat.getColor(
                appContext,
                telemetry.isNetworkConnected() ? R.color.status_ok : R.color.status_error));
        tvAudioStatus.setText(telemetry.isInternalAudioActive() ? "Audio: Internal ON" : "Audio: Standby");

        if (activeSession) {
            btnStartStop.setImageResource(R.drawable.ic_stop);
            btnStartStop.setContentDescription("Stop Streaming");
            btnStartStop.setBackgroundResource(R.drawable.bg_overlay_danger_btn);
            btnPauseResume.setVisibility(View.VISIBLE);
            btnPauseResume.setImageResource(telemetry.isPaused() ? R.drawable.ic_play : R.drawable.ic_pause);
            btnPauseResume.setContentDescription(telemetry.isPaused() ? "Resume Streaming" : "Pause Streaming");
        } else {
            btnStartStop.setImageResource(R.drawable.ic_play);
            btnStartStop.setContentDescription("Start Streaming");
            btnStartStop.setBackgroundResource(R.drawable.bg_overlay_primary_btn);
            btnPauseResume.setVisibility(View.GONE);
        }
    }

    public void onConfigurationChanged() {
        windowManager.handleScreenRotation();
    }

    public void dismiss() {
        windowManager.dismiss();
        rootView = null;
        stateRepository.updateTelemetry(stateRepository.getCurrentTelemetry().toBuilder()
                .setOverlayVisible(false)
                .build());
    }

    public boolean isShowing() {
        return windowManager.isShowing();
    }

    @NonNull
    public static String formatDuration(long totalSeconds) {
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        if (hours > 0) {
            return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }
}
