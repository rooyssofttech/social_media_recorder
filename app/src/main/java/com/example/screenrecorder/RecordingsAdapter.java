package com.example.screenrecorder;

import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.util.LruCache;
import android.util.Size;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.checkbox.MaterialCheckBox;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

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

    public interface OnRecordingActionListener {
        void onRecordingClick(RecordingItem item);

        void onRecordingLongClick(RecordingItem item);

        void onMoreClick(RecordingItem item, View anchor);

        void onSelectionChanged(int selectedCount, int totalCount);
    }

    private final List<RecordingItem> items = new ArrayList<>();
    private final Set<Uri> selectedUris = new LinkedHashSet<>();
    private final OnRecordingActionListener listener;
    private boolean selectionMode = false;
    private final ExecutorService thumbExecutor = Executors.newFixedThreadPool(2);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LruCache<Uri, Bitmap> thumbCache = new LruCache<Uri, Bitmap>(4 * 1024 * 1024) {
        @Override
        protected int sizeOf(@NonNull Uri key, @NonNull Bitmap value) {
            return value.getByteCount();
        }
    };

    public RecordingsAdapter(OnRecordingActionListener listener) {
        this.listener = listener;
    }

    public void submitList(List<RecordingItem> newItems) {
        items.clear();
        items.addAll(newItems);

        if (!selectedUris.isEmpty()) {
            Set<Uri> validUris = new HashSet<>();
            for (RecordingItem item : items) {
                validUris.add(item.uri);
            }
            selectedUris.retainAll(validUris);
            if (items.isEmpty()) {
                selectionMode = false;
            }
        }
        notifyDataSetChanged();
        if (selectionMode) {
            listener.onSelectionChanged(selectedUris.size(), items.size());
        }
    }

    public boolean isSelectionMode() {
        return selectionMode;
    }

    public void enterSelectionMode(@Nullable RecordingItem initialItem) {
        selectionMode = true;
        selectedUris.clear();
        if (initialItem != null) {
            selectedUris.add(initialItem.uri);
        }
        notifyDataSetChanged();
        listener.onSelectionChanged(selectedUris.size(), items.size());
    }

    public void exitSelectionMode() {
        if (!selectionMode && selectedUris.isEmpty()) {
            return;
        }
        selectionMode = false;
        selectedUris.clear();
        notifyDataSetChanged();
        listener.onSelectionChanged(0, items.size());
    }

    public void toggleSelection(@NonNull RecordingItem item) {
        if (selectedUris.contains(item.uri)) {
            selectedUris.remove(item.uri);
        } else {
            selectedUris.add(item.uri);
        }
        int idx = items.indexOf(item);
        if (idx >= 0) {
            notifyItemChanged(idx);
        } else {
            notifyDataSetChanged();
        }
        listener.onSelectionChanged(selectedUris.size(), items.size());
    }

    public void selectAll() {
        selectedUris.clear();
        for (RecordingItem item : items) {
            selectedUris.add(item.uri);
        }
        notifyDataSetChanged();
        listener.onSelectionChanged(selectedUris.size(), items.size());
    }

    public void clearSelection() {
        selectedUris.clear();
        notifyDataSetChanged();
        listener.onSelectionChanged(0, items.size());
    }

    public boolean areAllSelected() {
        return !items.isEmpty() && selectedUris.size() == items.size();
    }

    public int getSelectedCount() {
        return selectedUris.size();
    }

    @NonNull
    public List<RecordingItem> getSelectedItems() {
        List<RecordingItem> result = new ArrayList<>();
        for (RecordingItem item : items) {
            if (selectedUris.contains(item.uri)) {
                result.add(item);
            }
        }
        return result;
    }

    @NonNull
    public List<Uri> getSelectedUris() {
        return new ArrayList<>(selectedUris);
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
        Context ctx = holder.itemView.getContext();

        holder.tvTitle.setText(item.displayName);
        String sizeStr = Formatter.formatShortFileSize(ctx, item.sizeBytes);
        String dateStr = DateFormat.format("MMM dd, HH:mm", new Date(item.dateAddedSec * 1000L)).toString();
        holder.tvMeta.setText(dateStr + " • " + sizeStr);
        holder.ivTypeIcon.setTag(item.uri);
        Bitmap cachedThumb = thumbCache.get(item.uri);
        if (cachedThumb != null && !cachedThumb.isRecycled()) {
            holder.ivTypeIcon.setScaleType(ImageView.ScaleType.CENTER_CROP);
            holder.ivTypeIcon.setImageBitmap(cachedThumb);
        } else {
            holder.ivTypeIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            holder.ivTypeIcon.setImageResource(item.isVideo ? R.drawable.ic_video : R.drawable.ic_image);
            thumbExecutor.execute(() -> {
                try {
                    Bitmap thumb = ctx.getContentResolver().loadThumbnail(item.uri, new Size(160, 160), null);
                    if (thumb != null) {
                        thumbCache.put(item.uri, thumb);
                        mainHandler.post(() -> {
                            Object tag = holder.ivTypeIcon.getTag();
                            if (item.uri.equals(tag)) {
                                holder.ivTypeIcon.setScaleType(ImageView.ScaleType.CENTER_CROP);
                                holder.ivTypeIcon.setImageBitmap(thumb);
                            }
                        });
                    }
                } catch (Exception ignored) {
                }
            });
        }

        boolean selected = selectionMode && selectedUris.contains(item.uri);
        holder.cbSelect.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        holder.cbSelect.setChecked(selected);

        holder.ivActionIcon.setVisibility(!selectionMode && item.isVideo ? View.VISIBLE : View.GONE);
        holder.btnMore.setVisibility(selectionMode ? View.GONE : View.VISIBLE);

        int strokeColor = ContextCompat.getColor(ctx, selected ? R.color.primary : R.color.card_stroke);
        holder.cardItem.setStrokeColor(strokeColor);
        holder.cardItem.setStrokeWidth(selected ? 3 : 1);

        holder.itemView.setOnClickListener(v -> {
            if (selectionMode) {
                toggleSelection(item);
            } else {
                listener.onRecordingClick(item);
            }
        });

        holder.itemView.setOnLongClickListener(v -> {
            listener.onRecordingLongClick(item);
            return true;
        });

        holder.btnMore.setOnClickListener(v -> listener.onMoreClick(item, v));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        final MaterialCardView cardItem;
        final MaterialCheckBox cbSelect;
        final ImageView ivTypeIcon;
        final ImageView ivActionIcon;
        final ImageButton btnMore;
        final TextView tvTitle;
        final TextView tvMeta;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            cardItem = itemView.findViewById(R.id.cardItem);
            cbSelect = itemView.findViewById(R.id.cbSelect);
            ivTypeIcon = itemView.findViewById(R.id.ivTypeIcon);
            ivActionIcon = itemView.findViewById(R.id.ivActionIcon);
            btnMore = itemView.findViewById(R.id.btnMore);
            tvTitle = itemView.findViewById(R.id.tvVideoTitle);
            tvMeta = itemView.findViewById(R.id.tvVideoMeta);
        }
    }
}
