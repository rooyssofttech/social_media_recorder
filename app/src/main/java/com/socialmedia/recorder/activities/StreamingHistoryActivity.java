package com.socialmedia.recorder.activities;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.socialmedia.recorder.R;
import com.socialmedia.recorder.models.StreamingSession;
import com.socialmedia.recorder.overlay.FloatingOverlayController;
import com.socialmedia.recorder.viewmodels.HistoryViewModel;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Displays lightweight SQLite streaming session metadata history with one-tap clear.
 */
public class StreamingHistoryActivity extends AppCompatActivity {
    private HistoryAdapter adapter;
    private TextView tvEmpty;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_streaming_history);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material);
        toolbar.setNavigationOnClickListener(v -> finish());

        tvEmpty = findViewById(R.id.tv_history_empty);
        RecyclerView rv = findViewById(R.id.rv_history);
        rv.setLayoutManager(new LinearLayoutManager(this));
        adapter = new HistoryAdapter();
        rv.setAdapter(adapter);

        HistoryViewModel viewModel = new ViewModelProvider(this).get(HistoryViewModel.class);
        viewModel.getSessions().observe(this, list -> {
            List<StreamingSession> items = list != null ? list : Collections.emptyList();
            adapter.submitList(items);
            tvEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        });

        findViewById(R.id.btn_clear_history).setOnClickListener(v -> viewModel.clearHistory());
    }

    private static final class HistoryAdapter extends RecyclerView.Adapter<HistoryAdapter.Holder> {
        private List<StreamingSession> items = Collections.emptyList();
        private final SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);

        void submitList(@NonNull List<StreamingSession> list) {
            this.items = list;
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_streaming_history, parent, false);
            return new Holder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder h, int position) {
            StreamingSession s = items.get(position);
            h.tvPlatform.setText(s.getPlatform().getDisplayName() + " • " + s.getStreamTitle());
            h.tvStatus.setText(s.getStatusLabel());
            String dateStr = df.format(new Date(s.getStartTimeMs()));
            h.tvDetails.setText(dateStr
                    + " • " + FloatingOverlayController.formatDuration(s.getDurationSeconds())
                    + " • " + s.getResolutionLabel() + " @ " + s.getFps() + "fps"
                    + " • Avg " + s.getAverageBitrateKbps() + " kbps"
                    + " • Dropped " + s.getDroppedFrames());
            if (s.getErrorMessage() != null && !s.getErrorMessage().isEmpty()) {
                h.tvError.setVisibility(View.VISIBLE);
                h.tvError.setText(s.getErrorMessage());
            } else {
                h.tvError.setVisibility(View.GONE);
            }
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static final class Holder extends RecyclerView.ViewHolder {
            final TextView tvPlatform;
            final TextView tvStatus;
            final TextView tvDetails;
            final TextView tvError;

            Holder(@NonNull View itemView) {
                super(itemView);
                tvPlatform = itemView.findViewById(R.id.tv_hist_platform);
                tvStatus = itemView.findViewById(R.id.tv_hist_status);
                tvDetails = itemView.findViewById(R.id.tv_hist_details);
                tvError = itemView.findViewById(R.id.tv_hist_error);
            }
        }
    }
}
