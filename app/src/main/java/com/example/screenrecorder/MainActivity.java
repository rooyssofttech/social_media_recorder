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
            updateRecordingUi(recording);
            if (!recording) {
                loadRecordings();
            }
        }
    };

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
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        settings = new WatermarkSettings(this);
        projectionManager = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);

        adapter = new RecordingsAdapter(this::openVideo);
        binding.rvRecordings.setLayoutManager(new LinearLayoutManager(this));
        binding.rvRecordings.setAdapter(adapter);

        binding.btnSettings.setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));

        binding.btnRecordToggle.setOnClickListener(v -> {
            if (ScreenRecordService.isRecording()) {
                Intent stopIntent = new Intent(this, ScreenRecordService.class);
                stopIntent.setAction(ScreenRecordService.ACTION_STOP);
                startService(stopIntent);
            } else {
                startRecordingFlow();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSettingsSummary();
        updateRecordingUi(ScreenRecordService.isRecording());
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

    private void updateRecordingUi(boolean recording) {
        if (recording) {
            binding.tvStatus.setText(R.string.recording_in_progress);
            binding.btnRecordToggle.setText(R.string.stop_recording);
            binding.btnRecordToggle.setBackgroundColor(ContextCompat.getColor(this, R.color.primary_dark));
        } else {
            binding.tvStatus.setText(R.string.ready_to_record);
            binding.btnRecordToggle.setText(R.string.start_recording);
            binding.btnRecordToggle.setBackgroundColor(ContextCompat.getColor(this, R.color.primary));
        }
    }

    private void loadRecordings() {
        List<RecordingsAdapter.RecordingItem> list = new ArrayList<>();
        String[] projection = {
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.DATE_ADDED
        };
        String selection = MediaStore.Video.Media.DISPLAY_NAME + " LIKE ?";
        String[] selectionArgs = {"ScreenRec_%"};
        String sortOrder = MediaStore.Video.Media.DATE_ADDED + " DESC";

        try (Cursor cursor = getContentResolver().query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection, selection, selectionArgs, sortOrder)) {
            if (cursor != null) {
                int idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID);
                int nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME);
                int sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE);
                int dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED);
                while (cursor.moveToNext()) {
                    long id = cursor.getLong(idCol);
                    String name = cursor.getString(nameCol);
                    long size = cursor.getLong(sizeCol);
                    long date = cursor.getLong(dateCol);
                    Uri uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
                    list.add(new RecordingsAdapter.RecordingItem(uri, name, size, date));
                }
            }
        } catch (Exception ignored) {
        }

        adapter.submitList(list);
        binding.tvEmptyRecordings.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void openVideo(RecordingsAdapter.RecordingItem item) {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(item.uri, "video/mp4");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "No video player found", Toast.LENGTH_SHORT).show();
        }
    }
}
