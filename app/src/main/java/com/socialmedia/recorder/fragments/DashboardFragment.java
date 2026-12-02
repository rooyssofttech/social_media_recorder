package com.socialmedia.recorder.fragments;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.button.MaterialButton;
import com.socialmedia.recorder.R;
import com.socialmedia.recorder.activities.DashboardActivity;
import com.socialmedia.recorder.activities.PermissionActivity;
import com.socialmedia.recorder.activities.PrivacyAboutActivity;
import com.socialmedia.recorder.activities.StreamingHistoryActivity;
import com.socialmedia.recorder.activities.StreamingStatusActivity;
import com.socialmedia.recorder.models.PlatformAccount;
import com.socialmedia.recorder.models.StreamingTelemetry;
import com.socialmedia.recorder.overlay.FloatingOverlayController;
import com.socialmedia.recorder.services.FloatingOverlayService;
import com.socialmedia.recorder.services.RecordingForegroundService;
import com.socialmedia.recorder.streaming.StreamingStatus;
import com.socialmedia.recorder.utils.PermissionManager;
import com.socialmedia.recorder.viewmodels.DashboardViewModel;

/**
 * Primary Dashboard UI showing platform connection, capture/encoder/network telemetry,
 * start/stop live stream buttons, floating controller toggle, and app quick actions.
 */
public class DashboardFragment extends Fragment {
    private DashboardViewModel viewModel;

    private TextView tvPlatform;
    private TextView tvStatusPill;
    private TextView tvConnectionStatus;
    private TextView tvErrorBanner;
    private TextView tvScreenStatus;
    private TextView tvNetworkStatus;
    private TextView tvAudioStatus;
    private TextView tvResolution;
    private TextView tvFps;
    private TextView tvBitrate;
    private TextView tvDuration;
    private TextView tvDropped;

    private MaterialButton btnStartStream;
    private MaterialButton btnStopStream;
    private MaterialButton btnToggleOverlay;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_dashboard, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        viewModel = new ViewModelProvider(requireActivity()).get(DashboardViewModel.class);

        tvPlatform = view.findViewById(R.id.tv_dash_platform);
        tvStatusPill = view.findViewById(R.id.tv_dash_status_pill);
        tvConnectionStatus = view.findViewById(R.id.tv_dash_connection_status);
        tvErrorBanner = view.findViewById(R.id.tv_dash_error_banner);
        tvScreenStatus = view.findViewById(R.id.tv_dash_screen_status);
        tvNetworkStatus = view.findViewById(R.id.tv_dash_network_status);
        tvAudioStatus = view.findViewById(R.id.tv_dash_audio_status);
        tvResolution = view.findViewById(R.id.tv_dash_resolution);
        tvFps = view.findViewById(R.id.tv_dash_fps);
        tvBitrate = view.findViewById(R.id.tv_dash_bitrate);
        tvDuration = view.findViewById(R.id.tv_dash_duration);
        tvDropped = view.findViewById(R.id.tv_dash_dropped);

        btnStartStream = view.findViewById(R.id.btn_dash_start_stream);
        btnStopStream = view.findViewById(R.id.btn_dash_stop_stream);
        btnToggleOverlay = view.findViewById(R.id.btn_dash_toggle_overlay);

        btnStartStream.setOnClickListener(v -> {
            if (getActivity() instanceof DashboardActivity) {
                ((DashboardActivity) getActivity()).requestStartBroadcastFlow();
            }
        });

        btnStopStream.setOnClickListener(v ->
                RecordingForegroundService.stopCapture(requireContext()));

        btnToggleOverlay.setOnClickListener(v -> {
            StreamingTelemetry current = viewModel.getTelemetry().getValue();
            if (current != null && current.isOverlayVisible()) {
                FloatingOverlayService.hideOverlay(requireContext());
            } else if (!PermissionManager.canDrawOverlays(requireContext())) {
                Toast.makeText(requireContext(),
                        "Grant Display Over Other Apps permission for the Floating Controller.",
                        Toast.LENGTH_LONG).show();
                startActivity(new Intent(requireContext(), PermissionActivity.class));
            } else {
                FloatingOverlayService.showOverlay(requireContext());
            }
        });

        view.findViewById(R.id.btn_dash_open_facebook)
                .setOnClickListener(v -> openTargetApp("com.facebook.katana", "https://www.facebook.com"));
        view.findViewById(R.id.btn_dash_open_instagram)
                .setOnClickListener(v -> openTargetApp("com.instagram.android", "https://www.instagram.com"));
        view.findViewById(R.id.btn_dash_permissions)
                .setOnClickListener(v -> startActivity(new Intent(requireContext(), PermissionActivity.class)));
        view.findViewById(R.id.btn_dash_live_status)
                .setOnClickListener(v -> startActivity(new Intent(requireContext(), StreamingStatusActivity.class)));
        view.findViewById(R.id.btn_dash_history)
                .setOnClickListener(v -> startActivity(new Intent(requireContext(), StreamingHistoryActivity.class)));
        view.findViewById(R.id.btn_dash_privacy)
                .setOnClickListener(v -> startActivity(new Intent(requireContext(), PrivacyAboutActivity.class)));

        viewModel.getTelemetry().observe(getViewLifecycleOwner(), this::renderTelemetry);
        viewModel.getSettings().observe(getViewLifecycleOwner(), s -> refreshAccountSummary());
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshAccountSummary();
    }

    private void refreshAccountSummary() {
        PlatformAccount acct = viewModel.getSelectedPlatformAccount();
        tvPlatform.setText("Platform: " + acct.getPlatform().getDisplayName());
        if (acct.isConnected()) {
            tvConnectionStatus.setText("Connected: " + acct.getDisplayName() + " (" + acct.getAccountType() + ")");
            tvConnectionStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.status_ok));
        } else {
            tvConnectionStatus.setText("Account: Not configured — open Platforms tab to connect");
            tvConnectionStatus.setTextColor(ContextCompat.getColor(requireContext(), R.color.status_warning));
        }
    }

    private void renderTelemetry(@NonNull StreamingTelemetry t) {
        StreamingStatus status = t.getStatus();
        tvStatusPill.setText(t.isPaused() ? "Paused" : status.getLabel());
        int statusColor;
        if (status == StreamingStatus.LIVE) {
            statusColor = R.color.live_red;
        } else if (status == StreamingStatus.FAILED) {
            statusColor = R.color.status_error;
        } else if (status.isStreamingOrStarting()) {
            statusColor = R.color.status_warning;
        } else {
            statusColor = R.color.text_primary;
        }
        tvStatusPill.setTextColor(ContextCompat.getColor(requireContext(), statusColor));

        if (t.getErrorMessage() != null && !t.getErrorMessage().isEmpty()) {
            tvErrorBanner.setVisibility(View.VISIBLE);
            tvErrorBanner.setText(t.getErrorMessage());
        } else {
            tvErrorBanner.setVisibility(View.GONE);
        }

        boolean active = status.isStreamingOrStarting();
        btnStartStream.setEnabled(!active);
        btnStopStream.setEnabled(active);

        btnToggleOverlay.setText(t.isOverlayVisible()
                ? getString(R.string.action_hide_overlay)
                : getString(R.string.action_launch_overlay));

        tvScreenStatus.setText(t.isScreenCaptureActive() ? "Active (Surface H.264)" : "Standby");
        tvNetworkStatus.setText(t.getNetworkLabel());
        tvNetworkStatus.setTextColor(ContextCompat.getColor(
                requireContext(),
                t.isNetworkConnected() ? R.color.status_ok : R.color.status_error));
        tvAudioStatus.setText(t.getInternalAudioStatusText());
        tvResolution.setText("Res: " + t.getResolutionLabel());
        tvFps.setText("FPS: " + t.getFps());
        tvBitrate.setText("Upload: " + t.getUploadBitrateKbps() + " kbps");
        tvDuration.setText("Duration: " + FloatingOverlayController.formatDuration(t.getDurationSeconds()));
        tvDropped.setText("Dropped frames: " + t.getDroppedFrames());
    }

    private void openTargetApp(@NonNull String packageName, @NonNull String fallbackUrl) {
        Intent launch = requireContext().getPackageManager().getLaunchIntentForPackage(packageName);
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(launch);
        } else {
            Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl));
            startActivity(browser);
        }
    }
}
