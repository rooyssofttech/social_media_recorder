package com.example.screenrecorder;

import android.app.PendingIntent;
import android.app.RecoverableSecurityException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.text.format.DateFormat;
import android.text.format.Formatter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Shared helper for MediaStore delete (single & batch), rename, share, and metadata inspection.
 */
public final class MediaFileHelper {

    public interface DeleteResultCallback {
        void onDeleted(int deletedCount);

        void onPermissionRequired(@NonNull IntentSender intentSender);

        void onFailed();
    }

    private MediaFileHelper() {
    }

    public static void deleteMediaItems(@NonNull Context context,
                                        @NonNull List<Uri> uris,
                                        @NonNull DeleteResultCallback callback) {
        if (uris.isEmpty()) {
            callback.onDeleted(0);
            return;
        }

        ContentResolver resolver = context.getContentResolver();
        int deletedCount = 0;
        List<Uri> needsPermission = new ArrayList<>();
        IntentSender qPendingSender = null;

        for (Uri uri : uris) {
            try {
                int rows = resolver.delete(uri, null, null);
                if (rows > 0) {
                    deletedCount++;
                } else {
                    needsPermission.add(uri);
                }
            } catch (SecurityException se) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && se instanceof RecoverableSecurityException) {
                    needsPermission.add(uri);
                    if (qPendingSender == null) {
                        qPendingSender = ((RecoverableSecurityException) se)
                                .getUserAction()
                                .getActionIntent()
                                .getIntentSender();
                    }
                } else {
                    needsPermission.add(uri);
                }
            } catch (Exception ignored) {
                needsPermission.add(uri);
            }
        }

        if (needsPermission.isEmpty()) {
            callback.onDeleted(deletedCount);
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                PendingIntent pi = MediaStore.createDeleteRequest(resolver, needsPermission);
                callback.onPermissionRequired(pi.getIntentSender());
                return;
            } catch (Exception ignored) {
            }
        } else if (qPendingSender != null) {
            callback.onPermissionRequired(qPendingSender);
            return;
        }

        if (deletedCount > 0) {
            callback.onDeleted(deletedCount);
        } else {
            callback.onFailed();
        }
    }

    public static boolean renameMediaItem(@NonNull Context context,
                                          @NonNull Uri uri,
                                          @NonNull String newDisplayName) {
        String trimmed = newDisplayName.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, trimmed);
            int updated = context.getContentResolver().update(uri, values, null, null);
            return updated > 0;
        } catch (Exception e) {
            return false;
        }
    }

    public static void shareSingle(@NonNull Context context,
                                   @NonNull Uri uri,
                                   boolean isVideo,
                                   @NonNull String chooserTitle) {
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType(isVideo ? "video/mp4" : "image/png");
        share.putExtra(Intent.EXTRA_STREAM, uri);
        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        context.startActivity(Intent.createChooser(share, chooserTitle));
    }

    public static void shareMultiple(@NonNull Context context,
                                     @NonNull List<RecordingsAdapter.RecordingItem> items,
                                     @NonNull String chooserTitle) {
        if (items.isEmpty()) {
            return;
        }
        if (items.size() == 1) {
            RecordingsAdapter.RecordingItem single = items.get(0);
            shareSingle(context, single.uri, single.isVideo, chooserTitle);
            return;
        }

        boolean hasVideo = false;
        boolean hasImage = false;
        ArrayList<Uri> uris = new ArrayList<>(items.size());
        for (RecordingsAdapter.RecordingItem item : items) {
            uris.add(item.uri);
            if (item.isVideo) {
                hasVideo = true;
            } else {
                hasImage = true;
            }
        }

        String mimeType = (hasVideo && hasImage) ? "*/*" : (hasVideo ? "video/mp4" : "image/png");
        Intent share = new Intent(Intent.ACTION_SEND_MULTIPLE);
        share.setType(mimeType);
        share.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        context.startActivity(Intent.createChooser(share, chooserTitle));
    }

    @NonNull
    public static String buildDetailsText(@NonNull Context context,
                                          @NonNull RecordingsAdapter.RecordingItem item) {
        StringBuilder sb = new StringBuilder();
        sb.append("Name: ").append(item.displayName).append("\n");
        sb.append("Type: ").append(item.isVideo ? "Video (MP4)" : "Screenshot (PNG)").append("\n");
        sb.append("Size: ").append(Formatter.formatFileSize(context, item.sizeBytes)).append("\n");
        String dateStr = DateFormat.format("MMM dd, yyyy • HH:mm:ss", new Date(item.dateAddedSec * 1000L)).toString();
        sb.append("Created: ").append(dateStr);

        if (item.isVideo) {
            VideoMeta meta = readVideoMeta(context, item.uri);
            if (meta != null) {
                if (meta.durationMs > 0) {
                    sb.append("\nDuration: ").append(formatDuration(meta.durationMs));
                }
                if (meta.width > 0 && meta.height > 0) {
                    sb.append("\nResolution: ").append(meta.width).append(" × ").append(meta.height);
                }
            }
        } else {
            int[] dims = readImageDimensions(context, item.uri);
            if (dims != null) {
                sb.append("\nResolution: ").append(dims[0]).append(" × ").append(dims[1]);
            }
        }
        return sb.toString();
    }

    @Nullable
    private static VideoMeta readVideoMeta(@NonNull Context context, @NonNull Uri uri) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, uri);
            String durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            String wStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String hStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            long dur = durStr != null ? Long.parseLong(durStr) : 0L;
            int w = wStr != null ? Integer.parseInt(wStr) : 0;
            int h = hStr != null ? Integer.parseInt(hStr) : 0;
            return new VideoMeta(dur, w, h);
        } catch (Exception e) {
            return null;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
    }

    @Nullable
    private static int[] readImageDimensions(@NonNull Context context, @NonNull Uri uri) {
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) {
                return null;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(is, null, opts);
            if (opts.outWidth > 0 && opts.outHeight > 0) {
                return new int[]{opts.outWidth, opts.outHeight};
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    @NonNull
    public static String formatDuration(long durationMs) {
        long totalSec = Math.max(0L, durationMs / 1000L);
        long hours = totalSec / 3600L;
        long minutes = (totalSec % 3600L) / 60L;
        long seconds = totalSec % 60L;
        if (hours > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }

    private static final class VideoMeta {
        final long durationMs;
        final int width;
        final int height;

        VideoMeta(long durationMs, int width, int height) {
            this.durationMs = durationMs;
            this.width = width;
            this.height = height;
        }
    }
}
