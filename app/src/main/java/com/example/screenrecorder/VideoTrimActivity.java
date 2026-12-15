package com.example.screenrecorder;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.View;
import android.widget.SeekBar;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.example.screenrecorder.databinding.ActivityVideoTrimBinding;
import com.example.screenrecorder.recorder.VideoTrimHelper;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class VideoTrimActivity extends AppCompatActivity {

    public static final String EXTRA_URI = "extra_uri";
    public static final String EXTRA_TITLE = "extra_title";

    private static final String PREFS_CROP = "video_crop_once_prefs";
    private static final String KEY_CROP_SAVED_ONCE = "crop_saved_once";
    private static final String KEY_CROP_LEFT = "crop_left";
    private static final String KEY_CROP_TOP = "crop_top";
    private static final String KEY_CROP_RIGHT = "crop_right";
    private static final String KEY_CROP_BOTTOM = "crop_bottom";

    private ActivityVideoTrimBinding binding;
    private Uri videoUri;
    private int videoDispW = 0;
    private int videoDispH = 0;
    private long totalDurationMs = 0;
    private long startTrimMs = 0;
    private long endTrimMs = 0;
    private float playbackSpeed = 1.15f;
    private Uri overlayAudioUri;
    private android.media.MediaPlayer previewMediaPlayer;

    private final ActivityResultLauncher<String[]> pickOverlayAudioLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    try {
                        getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } catch (Exception ignored) {
                    }
                    overlayAudioUri = uri;
                    String label = uri.getLastPathSegment() != null ? uri.getLastPathSegment() : "Audio selected";
                    binding.tvOverlayAudioName.setText("Added: " + label);
                    binding.btnClearOverlayAudio.setVisibility(View.VISIBLE);
                }
            });

    private final Handler progressHandler = new Handler(Looper.getMainLooper());
    private boolean isUserSeeking = false;
    private boolean isPlayingRangeOnly = false;

    private final Runnable progressRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isUserSeeking && binding != null) {
                int pos = binding.videoView.getCurrentPosition();
                binding.tvCurrentPlayhead.setText("Play: " + formatDuration(pos));

                if (totalDurationMs > 0) {
                    int progress = (int) ((pos * 1000L) / totalDurationMs);
                    binding.seekBarVideo.setProgress(progress);
                }

                if (isPlayingRangeOnly && pos >= endTrimMs) {
                    binding.videoView.pause();
                    isPlayingRangeOnly = false;
                    binding.btnPlayPausePreview.setVisibility(View.VISIBLE);
                }
            }
            progressHandler.postDelayed(this, 100);
        }
    };

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityVideoTrimBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        videoUri = getIntent().getParcelableExtra(EXTRA_URI);
        if (videoUri == null) {
            videoUri = getIntent().getData();
        }
        if (videoUri == null) {
            Toast.makeText(this, "Video not found", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        setupToolbar();
        loadVideoMetadata();
        setupCropOnceFields();
        setupPlayer();
        setupControls();
        setupSpeedControls();
        setupOverlayAudioControls();
    }

    private void setupOverlayAudioControls() {
        binding.btnAddOverlayAudio.setOnClickListener(v ->
                pickOverlayAudioLauncher.launch(new String[]{"audio/*"}));
        binding.btnClearOverlayAudio.setOnClickListener(v -> {
            overlayAudioUri = null;
            binding.tvOverlayAudioName.setText("No extra audio selected");
            binding.btnClearOverlayAudio.setVisibility(View.GONE);
        });
    }

    private void setupToolbar() {
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.btnExportTrim.setOnClickListener(v -> showExportDialog());
    }

    private void loadVideoMetadata() {
        try {
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            retriever.setDataSource(this, videoUri);
            String wStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
            String hStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
            String rStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            retriever.release();

            int w = wStr != null ? Integer.parseInt(wStr) : 0;
            int h = hStr != null ? Integer.parseInt(hStr) : 0;
            int r = rStr != null ? Integer.parseInt(rStr) : 0;
            int dispW = (r == 90 || r == 270) ? h : w;
            int dispH = (r == 90 || r == 270) ? w : h;
            if (dispW > 0 && dispH > 0) {
                videoDispW = dispW;
                videoDispH = dispH;
                binding.cropOverlay.post(() -> binding.cropOverlay.setVideoAspectRatio(dispW, dispH));
            }
        } catch (Exception ignored) {
        }
    }

    private void setupCropOnceFields() {
        binding.cropOverlay.setOnCropChangedListener((left, top, right, bottom) ->
                updateCropDimensionsLabel(left, top, right, bottom));

        SharedPreferences prefs = getSharedPreferences(PREFS_CROP, MODE_PRIVATE);
        boolean savedOnce = prefs.getBoolean(KEY_CROP_SAVED_ONCE, false);
        if (savedOnce) {
            float l = prefs.getFloat(KEY_CROP_LEFT, 0f);
            float t = prefs.getFloat(KEY_CROP_TOP, 0f);
            float r = prefs.getFloat(KEY_CROP_RIGHT, 1f);
            float b = prefs.getFloat(KEY_CROP_BOTTOM, 1f);
            binding.cropOverlay.setNormalizedCrop(l, t, r, b);
            binding.cropOverlay.setLocked(true);
            binding.tvCropSavedBadge.setVisibility(View.VISIBLE);
            binding.btnResetCrop.setVisibility(View.VISIBLE);
        } else {
            binding.cropOverlay.setLocked(false);
            binding.tvCropSavedBadge.setVisibility(View.GONE);
            binding.btnResetCrop.setVisibility(View.VISIBLE);
            updateCropDimensionsLabel(0f, 0f, 1f, 1f);
        }

        binding.btnResetCrop.setOnClickListener(v -> {
            prefs.edit()
                    .putBoolean(KEY_CROP_SAVED_ONCE, false)
                    .remove(KEY_CROP_LEFT)
                    .remove(KEY_CROP_TOP)
                    .remove(KEY_CROP_RIGHT)
                    .remove(KEY_CROP_BOTTOM)
                    .apply();
            binding.cropOverlay.setLocked(false);
            binding.cropOverlay.resetCrop();
            binding.tvCropSavedBadge.setVisibility(View.GONE);
        });
    }

    private void updateCropDimensionsLabel(float left, float top, float right, float bottom) {
        boolean isFull = left <= 0.01f && top <= 0.01f && right >= 0.99f && bottom >= 0.99f;
        if (isFull) {
            binding.tvCropDimensions.setText("Crop: Full Video");
        } else if (videoDispW > 0 && videoDispH > 0) {
            int cw = Math.max(16, (Math.round((right - left) * videoDispW) / 16) * 16);
            int ch = Math.max(16, (Math.round((bottom - top) * videoDispH) / 16) * 16);
            binding.tvCropDimensions.setText("Crop: " + cw + " × " + ch + " px");
        } else {
            int pctW = Math.round((right - left) * 100f);
            int pctH = Math.round((bottom - top) * 100f);
            binding.tvCropDimensions.setText("Crop: " + pctW + "% × " + pctH + "%");
        }
    }

    private void setupPlayer() {
        binding.videoView.setVideoURI(videoUri);
        binding.videoView.setOnPreparedListener(mp -> {
            previewMediaPlayer = mp;
            applyPreviewSpeed();
            totalDurationMs = binding.videoView.getDuration();
            if (endTrimMs == 0) {
                endTrimMs = totalDurationMs;
                updateTrimLabels();
            }
            binding.videoView.seekTo(1);
        });
        binding.videoView.setOnCompletionListener(mp ->
                binding.btnPlayPausePreview.setVisibility(View.VISIBLE));

        binding.playerContainer.setOnClickListener(v -> {
            if (binding.videoView.isPlaying()) {
                binding.videoView.pause();
                binding.btnPlayPausePreview.setVisibility(View.VISIBLE);
            } else {
                binding.videoView.start();
                binding.btnPlayPausePreview.setVisibility(View.GONE);
            }
        });

        binding.btnPlayPausePreview.setOnClickListener(v -> {
            binding.videoView.start();
            binding.btnPlayPausePreview.setVisibility(View.GONE);
        });
    }

    private void setupControls() {
        binding.seekBarVideo.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && totalDurationMs > 0) {
                    long seekMs = (progress * totalDurationMs) / 1000L;
                    binding.tvCurrentPlayhead.setText("Play: " + formatDuration(seekMs));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                isUserSeeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                isUserSeeking = false;
                if (totalDurationMs > 0) {
                    int seekMs = (int) ((seekBar.getProgress() * totalDurationMs) / 1000L);
                    binding.videoView.seekTo(seekMs);
                }
            }
        });

        binding.btnStartMinus.setOnClickListener(v -> {
            startTrimMs = Math.max(0, startTrimMs - 1000);
            updateTrimLabels();
            binding.videoView.seekTo((int) startTrimMs);
        });
        binding.btnStartPlus.setOnClickListener(v -> {
            startTrimMs = Math.min(endTrimMs - 500, startTrimMs + 1000);
            updateTrimLabels();
            binding.videoView.seekTo((int) startTrimMs);
        });
        binding.btnSetStart.setOnClickListener(v -> {
            long cur = binding.videoView.getCurrentPosition();
            if (cur < endTrimMs - 200) {
                startTrimMs = cur;
                updateTrimLabels();
            } else {
                Toast.makeText(this, "Start must be before End", Toast.LENGTH_SHORT).show();
            }
        });

        binding.btnEndMinus.setOnClickListener(v -> {
            endTrimMs = Math.max(startTrimMs + 500, endTrimMs - 1000);
            updateTrimLabels();
            binding.videoView.seekTo((int) endTrimMs);
        });
        binding.btnEndPlus.setOnClickListener(v -> {
            endTrimMs = Math.min(totalDurationMs, endTrimMs + 1000);
            updateTrimLabels();
            binding.videoView.seekTo((int) endTrimMs);
        });
        binding.btnSetEnd.setOnClickListener(v -> {
            long cur = binding.videoView.getCurrentPosition();
            if (cur > startTrimMs + 200) {
                endTrimMs = cur;
                updateTrimLabels();
            } else {
                Toast.makeText(this, "End must be after Start", Toast.LENGTH_SHORT).show();
            }
        });

        binding.btnPreviewSelection.setOnClickListener(v -> {
            isPlayingRangeOnly = true;
            binding.videoView.seekTo((int) startTrimMs);
            binding.videoView.start();
            binding.btnPlayPausePreview.setVisibility(View.GONE);
        });
    }

    private void updateTrimLabels() {
        long selectedMs = Math.max(0, endTrimMs - startTrimMs);
        binding.tvStartTime.setText("From: " + formatDuration(startTrimMs));
        binding.tvEndTime.setText("To: " + formatDuration(endTrimMs));
        binding.tvTrimDuration.setText("Selected: " + formatDuration(startTrimMs)
                + " - " + formatDuration(endTrimMs) + " (" + (selectedMs / 1000) + "s)");
    }

    private void showExportDialog() {
        if (endTrimMs - startTrimMs < 500) {
            Toast.makeText(this, "Selection too short (min 0.5s)", Toast.LENGTH_SHORT).show();
            return;
        }
        float cL = binding.cropOverlay.getNormLeft();
        float cT = binding.cropOverlay.getNormTop();
        float cR = binding.cropOverlay.getNormRight();
        float cB = binding.cropOverlay.getNormBottom();
        boolean isCropped = cL > 0.01f || cT > 0.01f || cR < 0.99f || cB < 0.99f;

        // Save gesture crop region once if cropped
        if (isCropped) {
            SharedPreferences prefs = getSharedPreferences(PREFS_CROP, MODE_PRIVATE);
            if (!prefs.getBoolean(KEY_CROP_SAVED_ONCE, false)) {
                prefs.edit()
                        .putBoolean(KEY_CROP_SAVED_ONCE, true)
                        .putFloat(KEY_CROP_LEFT, cL)
                        .putFloat(KEY_CROP_TOP, cT)
                        .putFloat(KEY_CROP_RIGHT, cR)
                        .putFloat(KEY_CROP_BOTTOM, cB)
                        .apply();
                binding.cropOverlay.setLocked(true);
                binding.tvCropSavedBadge.setVisibility(View.VISIBLE);
            }
        }

        String dimNote = isCropped ? ("\n" + binding.tvCropDimensions.getText()) : "";
        String speedNote = "\nPlayback Speed: " + String.format(Locale.US, "%.2fx", playbackSpeed);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Export Video")
                .setMessage("Export selected clip (" + formatDuration(startTrimMs)
                        + " - " + formatDuration(endTrimMs) + ")?" + dimNote + speedNote)
                .setPositiveButton("Export", (dialog, which) -> startExport(cL, cT, cR, cB))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void startExport(float cropLeft, float cropTop, float cropRight, float cropBottom) {
        if (binding.videoView.isPlaying()) {
            binding.videoView.pause();
        }
        binding.layoutExportProgress.setVisibility(View.VISIBLE);
        binding.btnExportTrim.setEnabled(false);

        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        File cacheDir = new File(getCacheDir(), "crops");
        if (!cacheDir.exists()) {
            cacheDir.mkdirs();
        }
        File tempOut = new File(cacheDir, "ScreenCrop_" + timestamp + ".mp4");

        float origVol = binding.cbMuteOriginalAudio.isChecked() ? 0.0f : 0.65f;
        float extraVol = binding.sbOverlayAudioVol.getProgress() / 100.0f;

        VideoTrimHelper.trimAndCropVideo(this, videoUri, tempOut, startTrimMs, endTrimMs,
                cropLeft, cropTop, cropRight, cropBottom, playbackSpeed,
                overlayAudioUri, origVol, extraVol,
                new VideoTrimHelper.TrimCallback() {
                    @Override
                    public void onProgress(int percent) {
                        runOnUiThread(() -> binding.tvExportProgress.setText("Processing video... " + percent + "%"));
                    }

                    @Override
                    public void onSuccess(File savedFile) {
                        boolean saved = saveToMediaStore(savedFile);
                        runOnUiThread(() -> {
                            binding.layoutExportProgress.setVisibility(View.GONE);
                            binding.btnExportTrim.setEnabled(true);
                            Toast.makeText(
                                    VideoTrimActivity.this,
                                    saved ? getString(R.string.crop_export_success) : "Failed to save video",
                                    Toast.LENGTH_LONG
                            ).show();
                            if (saved) {
                                finish();
                            }
                        });
                    }

                    @Override
                    public void onError(Exception e) {
                        runOnUiThread(() -> {
                            binding.layoutExportProgress.setVisibility(View.GONE);
                            binding.btnExportTrim.setEnabled(true);
                            Toast.makeText(VideoTrimActivity.this,
                                    "Crop failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        });
                    }
                });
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
            return false;
        }
    }

    private void setupSpeedControls() {
        binding.btnSpeed1x.setOnClickListener(v -> setPlaybackSpeed(1.0f));
        binding.btnSpeed115x.setOnClickListener(v -> setPlaybackSpeed(1.15f));
        binding.btnSpeed125x.setOnClickListener(v -> setPlaybackSpeed(1.25f));
        binding.btnSpeed15x.setOnClickListener(v -> setPlaybackSpeed(1.5f));
        binding.btnSpeed2x.setOnClickListener(v -> setPlaybackSpeed(2.0f));
        setPlaybackSpeed(1.15f);
    }

    private void setPlaybackSpeed(float speed) {
        this.playbackSpeed = speed;
        binding.tvSpeedLabel.setText(String.format(Locale.US, "Speed: %.2fx", speed));
        applyPreviewSpeed();
        highlightSpeedButton(binding.btnSpeed1x, Math.abs(speed - 1.0f) < 0.01f);
        highlightSpeedButton(binding.btnSpeed115x, Math.abs(speed - 1.15f) < 0.01f);
        highlightSpeedButton(binding.btnSpeed125x, Math.abs(speed - 1.25f) < 0.01f);
        highlightSpeedButton(binding.btnSpeed15x, Math.abs(speed - 1.5f) < 0.01f);
        highlightSpeedButton(binding.btnSpeed2x, Math.abs(speed - 2.0f) < 0.01f);
    }

    private void highlightSpeedButton(com.google.android.material.button.MaterialButton btn, boolean active) {
        btn.setBackgroundColor(active ? 0xFF3B50DF : 0x00000000);
        btn.setTextColor(0xFFFFFFFF);
    }

    private void applyPreviewSpeed() {
        if (previewMediaPlayer != null) {
            try {
                android.media.PlaybackParams params = previewMediaPlayer.getPlaybackParams();
                params.setSpeed(playbackSpeed);
                previewMediaPlayer.setPlaybackParams(params);
            } catch (Exception ignored) {
            }
        }
    }

    private static int parsePositiveInt(String s) {
        if (s.isEmpty()) return 0;
        try {
            return Math.max(0, Integer.parseInt(s));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String formatDuration(long ms) {
        long totalSec = Math.max(0, ms / 1000L);
        long mins = totalSec / 60L;
        long secs = totalSec % 60L;
        return String.format(Locale.US, "%02d:%02d", mins, secs);
    }

    @Override
    protected void onResume() {
        super.onResume();
        progressHandler.post(progressRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        progressHandler.removeCallbacks(progressRunnable);
        if (binding.videoView.isPlaying()) {
            binding.videoView.pause();
        }
    }
}
