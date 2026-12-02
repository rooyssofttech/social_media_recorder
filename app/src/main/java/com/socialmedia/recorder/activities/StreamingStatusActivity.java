package com.socialmedia.recorder.activities;

import android.os.Bundle;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.appbar.MaterialToolbar;
import com.socialmedia.recorder.R;
import com.socialmedia.recorder.overlay.FloatingOverlayController;
import com.socialmedia.recorder.viewmodels.StatusViewModel;

/**
 * Displays live stream status, encoder metrics, and real-time pipeline event log.
 */
public class StreamingStatusActivity extends AppCompatActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_streaming_status);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material);
        toolbar.setNavigationOnClickListener(v -> finish());

        TextView tvState = findViewById(R.id.tv_status_state);
        TextView tvMetrics = findViewById(R.id.tv_status_metrics);
        TextView tvEventLog = findViewById(R.id.tv_status_event_log);

        StatusViewModel viewModel = new ViewModelProvider(this).get(StatusViewModel.class);
        viewModel.getTelemetry().observe(this, t -> {
            tvState.setText("Status: " + t.getStatus().getLabel());
            String summary = "Platform       : " + t.getPlatform().getDisplayName() + "\n"
                    + "Resolution     : " + t.getResolutionLabel() + " @ " + t.getFps() + " FPS\n"
                    + "Screen Capture : " + (t.isScreenCaptureActive() ? "Active" : "Idle") + "\n"
                    + "Internal Audio : " + t.getInternalAudioStatusText() + "\n"
                    + "Network        : " + t.getNetworkLabel() + "\n"
                    + "Upload Bitrate : " + t.getUploadBitrateKbps() + " kbps\n"
                    + "Duration       : " + FloatingOverlayController.formatDuration(t.getDurationSeconds()) + "\n"
                    + "Video Sent     : " + t.getVideoFramesSent() + " frames\n"
                    + "Audio Sent     : " + t.getAudioFramesSent() + " frames\n"
                    + "Dropped Frames : " + t.getDroppedFrames();
            tvMetrics.setText(summary);
        });

        viewModel.getEventLog().observe(this, lines -> {
            if (lines == null || lines.isEmpty()) {
                tvEventLog.setText("No events yet.");
                return;
            }
            StringBuilder sb = new StringBuilder();
            for (String line : lines) {
                sb.append(line).append("\n");
            }
            tvEventLog.setText(sb.toString());
        });
    }
}
