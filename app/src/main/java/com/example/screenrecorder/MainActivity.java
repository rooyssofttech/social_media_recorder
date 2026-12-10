package com.example.screenrecorder;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.screenrecorder.databinding.ActivityMainBinding;
import com.example.screenrecorder.service.ScreenRecordService;
import com.example.screenrecorder.settings.WatermarkSettings;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private ActivityMainBinding binding;
    private WatermarkSettings settings;
    private RecordingsAdapter adapter;
    private MediaProjectionManager projectionManager;

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            boolean recording = intent.getBooleanExtra(ScreenRecordService.EXTRA_IS_RECORDING, false);
            boolean paused = intent.getBooleanExtra(ScreenRecordService.EXTRA_IS_PAUSED, false);
            updateRecordingUi(recording, paused);
            loadRecordings();
        }
    };

    private final ActivityResultLauncher<String[]> openVideoLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    Intent intent = new Intent(this, VideoPlayerActivity.class);
                    intent.putExtra(VideoPlayerActivity.EXTRA_URI, uri);
                    intent.putExtra(VideoPlayerActivity.EXTRA_TITLE, getString(R.string.open_video));
                    startActivity(intent);
                }
            });

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                Boolean audioGranted = result.getOrDefault(Manifest.permission.RECORD_AUDIO, false);
                if (Boolean.TRUE.equals(audioGranted)
                        || ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED) {
                    proceedToOverlayAndProjection();
                } else {
                    Toast.makeText(this, R.string.audio_permission_needed, Toast.LENGTH_LONG).show();
                }
            });

    private final ActivityResultLauncher<Intent> overlayLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (Settings.canDrawOverlays(this)) {
                    requestScreenCapture();
                } else {
                    Toast.makeText(this, R.string.overlay_permission_needed, Toast.LENGTH_LONG).show();
                }
            });

    private final ActivityResultLauncher<Intent> projectionLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    Intent serviceIntent = new Intent(this, ScreenRecordService.class);
                    serviceIntent.setAction(ScreenRecordService.ACTION_START);
                    serviceIntent.putExtra(ScreenRecordService.EXTRA_RESULT_CODE, result.getResultCode());
                    serviceIntent.putExtra(ScreenRecordService.EXTRA_RESULT_DATA, result.getData());
                    ContextCompat.startForegroundService(this, serviceIntent);

                    // Minimize the app so the user can watch their movie while the floating Stop button stays visible
                    moveTaskToBack(true);
                }
            });

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        settings = new WatermarkSettings(this);
        projectionManager = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);

        adapter = new RecordingsAdapter(this::openMediaItem);
        binding.rvRecordings.setLayoutManager(new LinearLayoutManager(this));
        binding.rvRecordings.setAdapter(adapter);

        binding.toolbar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.action_open_video) {
                openVideoLauncher.launch(new String[]{"video/*"});
                return true;
            } else if (id == R.id.action_settings) {
                startActivity(new Intent(this, SettingsActivity.class));
                return true;
            } else if (id == R.id.action_about) {
                startActivity(new Intent(this, AboutActivity.class));
                return true;
            }
            return false;
        });

        binding.btnRecordToggle.setOnClickListener(v -> {
            if (ScreenRecordService.isRecording()) {
                Intent stopIntent = new Intent(this, ScreenRecordService.class);
                stopIntent.setAction(ScreenRecordService.ACTION_STOP);
                startService(stopIntent);
            } else {
                startRecordingFlow();
            }
        });

        binding.btnPauseResume.setOnClickListener(v -> {
            if (ScreenRecordService.isRecording()) {
                Intent pauseIntent = new Intent(this, ScreenRecordService.class);
                pauseIntent.setAction(ScreenRecordService.ACTION_PAUSE_RESUME);
                startService(pauseIntent);
            }
        });

        binding.btnTakeScreenshot.setOnClickListener(v -> {
            if (ScreenRecordService.isRecording()) {
                Intent screenshotIntent = new Intent(this, ScreenRecordService.class);
                screenshotIntent.setAction(ScreenRecordService.ACTION_SCREENSHOT);
                startService(screenshotIntent);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSettingsSummary();
        updateRecordingUi(ScreenRecordService.isRecording(), ScreenRecordService.isPaused());
        loadRecordings();

        IntentFilter filter = new IntentFilter(ScreenRecordService.ACTION_STATE_CHANGED);
        ContextCompat.registerReceiver(this, stateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            unregisterReceiver(stateReceiver);
        } catch (IllegalArgumentException ignored) {
        }
    }

    private void startRecordingFlow() {
        List<String> needed = new ArrayList<>();
        if (settings.getAudioMode() != WatermarkSettings.AUDIO_NONE
                && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }

        if (!needed.isEmpty()) {
            permissionLauncher.launch(needed.toArray(new String[0]));
        } else {
            proceedToOverlayAndProjection();
        }
    }

    private void proceedToOverlayAndProjection() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, R.string.overlay_permission_needed, Toast.LENGTH_LONG).show();
            Intent intent = new Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())
            );
            overlayLauncher.launch(intent);
            return;
        }
        requestScreenCapture();
    }

    private void requestScreenCapture() {
        startActivityForResultCompat();
    }

    private void startActivityForResultCompat() {
        Intent captureIntent = projectionManager.createScreenCaptureIntent();
        projectionLauncher.launch(captureIntent);
    }

    private void refreshSettingsSummary() {
        String audioLabel;
        switch (settings.getAudioMode()) {
            case WatermarkSettings.AUDIO_INTERNAL_AND_MIC:
                audioLabel = getString(R.string.audio_internal_mic);
                break;
            case WatermarkSettings.AUDIO_MIC:
                audioLabel = getString(R.string.audio_mic);
                break;
            case WatermarkSettings.AUDIO_NONE:
                audioLabel = getString(R.string.audio_none);
                break;
            case WatermarkSettings.AUDIO_INTERNAL:
            default:
                audioLabel = getString(R.string.audio_internal);
                break;
        }
        binding.tvAudioSummary.setText("Audio: " + audioLabel);

        if (settings.isWatermarkEnabled() && !settings.getWatermarkText().isEmpty()) {
            binding.tvWatermarkSummary.setText(
                    "Watermark: \"" + settings.getWatermarkText() + "\" (" + positionName(settings.getWatermarkPosition()) + ")"
            );
        } else {
            binding.tvWatermarkSummary.setText("Watermark: Disabled");
        }
    }

    private String positionName(int pos) {
        switch (pos) {
            case WatermarkSettings.POS_TOP_LEFT:
                return getString(R.string.pos_top_left);
            case WatermarkSettings.POS_TOP_RIGHT:
                return getString(R.string.pos_top_right);
            case WatermarkSettings.POS_BOTTOM_LEFT:
                return getString(R.string.pos_bottom_left);
            case WatermarkSettings.POS_CENTER:
                return getString(R.string.pos_center);
            case WatermarkSettings.POS_BOTTOM_RIGHT:
            default:
                return getString(R.string.pos_bottom_right);
        }
    }

    private void updateRecordingUi(boolean recording, boolean paused) {
        if (recording) {
            binding.tvStatus.setText(paused ? R.string.recording_paused : R.string.recording_in_progress);
            binding.btnRecordToggle.setText(R.string.stop_recording);
            binding.btnRecordToggle.setBackgroundColor(ContextCompat.getColor(this, R.color.primary_dark));
            binding.btnPauseResume.setVisibility(View.VISIBLE);
            binding.btnPauseResume.setText(paused ? R.string.resume_recording : R.string.pause_recording);
            binding.btnTakeScreenshot.setVisibility(View.VISIBLE);
        } else {
            binding.tvStatus.setText(R.string.ready_to_record);
            binding.btnRecordToggle.setText(R.string.start_recording);
            binding.btnRecordToggle.setBackgroundColor(ContextCompat.getColor(this, R.color.primary));
            binding.btnPauseResume.setVisibility(View.GONE);
            binding.btnTakeScreenshot.setVisibility(View.GONE);
        }
    }

    private void loadRecordings() {
        List<RecordingsAdapter.RecordingItem> list = new ArrayList<>();
        queryMediaItems(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.DATE_ADDED,
                "ScreenRec_%",
                true,
                list
        );
        queryMediaItems(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.DATE_ADDED,
                "ScreenCrop_%",
                true,
                list
        );
        queryMediaItems(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.DATE_ADDED,
                "ScreenShot_%",
                false,
                list
        );
        list.sort((a, b) -> Long.compare(b.dateAddedSec, a.dateAddedSec));

        adapter.submitList(list);
        binding.tvEmptyRecordings.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void queryMediaItems(Uri contentUri, String idColName, String nameColName,
                                 String sizeColName, String dateColName,
                                 String prefixPattern, boolean isVideo,
                                 List<RecordingsAdapter.RecordingItem> out) {
        String[] projection = {idColName, nameColName, sizeColName, dateColName};
        String selection = nameColName + " LIKE ?";
        String[] selectionArgs = {prefixPattern};
        String sortOrder = dateColName + " DESC";

        try (Cursor cursor = getContentResolver().query(
                contentUri, projection, selection, selectionArgs, sortOrder)) {
            if (cursor != null) {
                int idCol = cursor.getColumnIndexOrThrow(idColName);
                int nameCol = cursor.getColumnIndexOrThrow(nameColName);
                int sizeCol = cursor.getColumnIndexOrThrow(sizeColName);
                int dateCol = cursor.getColumnIndexOrThrow(dateColName);
                while (cursor.moveToNext()) {
                    long id = cursor.getLong(idCol);
                    String name = cursor.getString(nameCol);
                    long size = cursor.getLong(sizeCol);
                    long date = cursor.getLong(dateCol);
                    Uri uri = ContentUris.withAppendedId(contentUri, id);
                    out.add(new RecordingsAdapter.RecordingItem(uri, name, size, date, isVideo));
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void openMediaItem(RecordingsAdapter.RecordingItem item) {
        Intent intent = new Intent(
                this,
                item.isVideo ? VideoPlayerActivity.class : ImageViewerActivity.class
        );
        intent.putExtra(item.isVideo ? VideoPlayerActivity.EXTRA_URI : ImageViewerActivity.EXTRA_URI, item.uri);
        intent.putExtra(item.isVideo ? VideoPlayerActivity.EXTRA_TITLE : ImageViewerActivity.EXTRA_TITLE, item.displayName);
        startActivity(intent);
    }
}
