package com.example.screenrecorder;

import android.net.Uri;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

public class RecordingsAdapter extends RecyclerView.Adapter<RecordingsAdapter.ViewHolder> {

    public static class RecordingItem {
        public final Uri uri;
        public final String displayName;
        public final long sizeBytes;
        public final long dateAddedSec;
        public final boolean isVideo;

        public RecordingItem(Uri uri, String displayName, long sizeBytes, long dateAddedSec, boolean isVideo) {
            this.uri = uri;
            this.displayName = displayName;
            this.sizeBytes = sizeBytes;
            this.dateAddedSec = dateAddedSec;
            this.isVideo = isVideo;
        }
    }

    public interface OnRecordingClickListener {
        void onRecordingClick(RecordingItem item);
    }

    private final List<RecordingItem> items = new ArrayList<>();
    private final OnRecordingClickListener listener;

    public RecordingsAdapter(OnRecordingClickListener listener) {
        this.listener = listener;
    }

    public void submitList(List<RecordingItem> newItems) {
        items.clear();
        items.addAll(newItems);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_recording, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        RecordingItem item = items.get(position);
        holder.tvTitle.setText(item.displayName);
        String sizeStr = Formatter.formatShortFileSize(holder.itemView.getContext(), item.sizeBytes);
        String dateStr = DateFormat.format("MMM dd, HH:mm", new Date(item.dateAddedSec * 1000L)).toString();
        holder.tvMeta.setText(dateStr + " • " + sizeStr);
        holder.ivTypeIcon.setImageResource(item.isVideo ? R.drawable.ic_video : R.drawable.ic_image);
        holder.ivActionIcon.setVisibility(item.isVideo ? View.VISIBLE : View.GONE);
        holder.itemView.setOnClickListener(v -> listener.onRecordingClick(item));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final ImageView ivTypeIcon;
        final ImageView ivActionIcon;
        final TextView tvTitle;
        final TextView tvMeta;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            ivTypeIcon = itemView.findViewById(R.id.ivTypeIcon);
            ivActionIcon = itemView.findViewById(R.id.ivActionIcon);
            tvTitle = itemView.findViewById(R.id.tvVideoTitle);
            tvMeta = itemView.findViewById(R.id.tvVideoMeta);
        }
    }
}
