package com.example.screenrecorder;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.IntentSender;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.ImageDecoder;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.InputType;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.EditText;
import android.widget.PopupMenu;
import android.widget.SeekBar;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.screenrecorder.databinding.ActivityMainBinding;
import com.example.screenrecorder.recorder.ImageTextVideoEncoder;
import com.example.screenrecorder.recorder.VoiceToneAnalyzer;
import com.example.screenrecorder.service.ScreenRecordService;
import com.example.screenrecorder.settings.WatermarkSettings;
import com.example.screenrecorder.social.SocialAccount;
import com.example.screenrecorder.social.SocialAccountManager;
import com.google.android.material.tabs.TabLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    private ActivityMainBinding binding;
    private WatermarkSettings settings;
    private VoiceCommandHelper voiceHelper;
    private RecordingsAdapter adapter;
    private MediaProjectionManager projectionManager;
    private final ExecutorService mediaLoadExecutor = Executors.newSingleThreadExecutor();
    private int mediaFilter = 0; // 0 = All, 1 = Videos, 2 = Screenshots

    private Uri ttvMediaUri;
    private boolean ttvIsInputVideo = false;
    private boolean ttvIsGenerating = false;
    private boolean ttvIsRecordingTone = false;
    private boolean ttvIsSpeakingPreview = false;
    private TextToSpeech ttvPreviewTts;
    private boolean ttvPreviewReady = false;
    private ValueAnimator ttvPreviewAnimator;

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            boolean recording = intent.getBooleanExtra(ScreenRecordService.EXTRA_IS_RECORDING, false);
            boolean paused = intent.getBooleanExtra(ScreenRecordService.EXTRA_IS_PAUSED, false);
            boolean live = intent.getBooleanExtra(ScreenRecordService.EXTRA_IS_LIVE, false);
            updateRecordingUi(recording, paused, live);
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

    private final ActivityResultLauncher<String[]> editVideoLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    Intent intent = new Intent(this, VideoTrimActivity.class);
                    intent.putExtra(VideoTrimActivity.EXTRA_URI, uri);
                    intent.putExtra(VideoTrimActivity.EXTRA_TITLE, getString(R.string.edit_videos));
                    startActivity(intent);
                }
            });

    private final ActivityResultLauncher<String[]> pickTtvImageLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    try {
                        getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } catch (Exception ignored) {
                    }
                    ttvMediaUri = uri;
                    ttvIsInputVideo = false;
                    showTtvImagePreview(uri);
                }
            });

    private final ActivityResultLauncher<String[]> pickTtvVideoLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    try {
                        getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } catch (Exception ignored) {
                    }
                    ttvMediaUri = uri;
                    ttvIsInputVideo = true;
                    showTtvVideoPreview(uri);
                }
            });

    private final ActivityResultLauncher<String[]> pickTtvAudioLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    analyzeUserAudioFile(uri);
                }
            });

    private final ActivityResultLauncher<String> micPermissionForToneLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (Boolean.TRUE.equals(granted)) {
                    recordUserVoiceTone();
                } else {
                    Toast.makeText(this, R.string.audio_permission_needed, Toast.LENGTH_SHORT).show();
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

    private final ActivityResultLauncher<IntentSenderRequest> deletePermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK) {
                    int count = adapter.isSelectionMode() ? adapter.getSelectedCount() : 1;
                    Toast.makeText(
                            this,
                            count > 1 ? getString(R.string.deleted_multi_toast, count) : getString(R.string.deleted_single_toast),
                            Toast.LENGTH_SHORT
                    ).show();
                    adapter.exitSelectionMode();
                    loadRecordings();
                } else {
                    Toast.makeText(this, R.string.delete_failed_toast, Toast.LENGTH_SHORT).show();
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
        voiceHelper = new VoiceCommandHelper(this, this::handleVoiceCommand);
        voiceHelper.attachMicFab();

        settings = new WatermarkSettings(this);
        projectionManager = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);

        adapter = new RecordingsAdapter(new RecordingsAdapter.OnRecordingActionListener() {
            @Override
            public void onRecordingClick(RecordingsAdapter.RecordingItem item) {
                openMediaItem(item);
            }

            @Override
            public void onRecordingLongClick(RecordingsAdapter.RecordingItem item) {
                if (!adapter.isSelectionMode()) {
                    adapter.enterSelectionMode(item);
                } else {
                    adapter.toggleSelection(item);
                }
            }

            @Override
            public void onMoreClick(RecordingsAdapter.RecordingItem item, View anchor) {
                showItemPopupMenu(item, anchor);
            }

            @Override
            public void onSelectionChanged(int selectedCount, int totalCount) {
                updateSelectionUi(selectedCount, totalCount);
            }
        });
        binding.rvRecordings.setLayoutManager(new LinearLayoutManager(this));
        binding.rvRecordings.setAdapter(adapter);

        binding.btnSelectMode.setOnClickListener(v -> adapter.enterSelectionMode(null));
        binding.btnCloseSelection.setOnClickListener(v -> adapter.exitSelectionMode());
        binding.btnSelectAll.setOnClickListener(v -> {
            if (adapter.areAllSelected()) {
                adapter.clearSelection();
            } else {
                adapter.selectAll();
            }
        });
        binding.btnShareSelected.setOnClickListener(v -> {
            List<RecordingsAdapter.RecordingItem> selected = adapter.getSelectedItems();
            if (!selected.isEmpty()) {
                MediaFileHelper.shareMultiple(this, selected, getString(R.string.share));
            }
        });
        binding.btnDeleteSelected.setOnClickListener(v -> confirmDeleteMultiple());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (adapter.isSelectionMode()) {
                    adapter.exitSelectionMode();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });

        binding.toolbar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.action_social_accounts) {
                startActivity(new Intent(this, SocialAccountsActivity.class));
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

        binding.tabLayout.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                boolean isRecordingTab = (tab.getPosition() == 0);
                binding.tabRecordingContainer.setVisibility(isRecordingTab ? View.VISIBLE : View.GONE);
                binding.tabTextToVideo.getRoot().setVisibility(isRecordingTab ? View.GONE : View.VISIBLE);
                if (!isRecordingTab && adapter.isSelectionMode()) {
                    adapter.exitSelectionMode();
                }
                if (isRecordingTab && binding.tabTextToVideo.vvTtvPreview.isPlaying()) {
                    binding.tabTextToVideo.vvTtvPreview.pause();
                } else if (!isRecordingTab && ttvIsInputVideo && ttvMediaUri != null) {
                    binding.tabTextToVideo.vvTtvPreview.start();
                }
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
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

        binding.btnSocialAccounts.setOnClickListener(v ->
                startActivity(new Intent(this, SocialAccountsActivity.class)));

        binding.btnEditVideos.setOnClickListener(v ->
                editVideoLauncher.launch(new String[]{"video/*"}));

        binding.btnPlayVideo.setOnClickListener(v ->
                openVideoLauncher.launch(new String[]{"video/*"}));

        binding.filterGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) {
                return;
            }
            if (checkedId == R.id.btnFilterVideos) {
                mediaFilter = 1;
            } else if (checkedId == R.id.btnFilterImages) {
                mediaFilter = 2;
            } else {
                mediaFilter = 0;
            }
            loadRecordings();
        });

        setupTextToVideoTab();

        binding.btnGoLive.setOnClickListener(v -> {
            if (ScreenRecordService.isRecording()) {
                Intent liveIntent = new Intent(this, ScreenRecordService.class);
                liveIntent.setAction(ScreenRecordService.ACTION_TOGGLE_LIVE);
                startService(liveIntent);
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
        updateRecordingUi(ScreenRecordService.isRecording(), ScreenRecordService.isPaused(), ScreenRecordService.isLive());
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

        SocialAccountManager accountManager = new SocialAccountManager(this);
        SocialAccount defAcc = accountManager.getDefaultAccount();
        if (defAcc != null) {
            binding.tvLiveAccountSummary.setText(
                    "Live Default: " + defAcc.platform.displayName + " (" + defAcc.accountName + ") • "
                            + accountManager.getAccountCount() + " connected"
            );
        } else {
            binding.tvLiveAccountSummary.setText("Live Default: Not connected");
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

    private void updateRecordingUi(boolean recording, boolean paused, boolean live) {
        if (recording) {
            binding.tvStatus.setText(paused ? R.string.recording_paused : R.string.recording_in_progress);
            binding.btnRecordToggle.setText(R.string.stop_recording);
            binding.btnRecordToggle.setBackgroundColor(ContextCompat.getColor(this, R.color.primary_dark));
            binding.btnPauseResume.setVisibility(View.VISIBLE);
            binding.btnPauseResume.setText(paused ? R.string.resume_recording : R.string.pause_recording);
            binding.btnGoLive.setVisibility(View.VISIBLE);
            binding.btnGoLive.setText(live ? R.string.stop_live : R.string.go_live);
            binding.btnGoLive.setBackgroundColor(ContextCompat.getColor(
                    this, live ? R.color.primary_dark : R.color.primary));
            binding.btnTakeScreenshot.setVisibility(View.VISIBLE);
        } else {
            binding.tvStatus.setText(R.string.ready_to_record);
            binding.btnRecordToggle.setText(R.string.start_recording);
            binding.btnRecordToggle.setBackgroundColor(ContextCompat.getColor(this, R.color.primary));
            binding.btnPauseResume.setVisibility(View.GONE);
            binding.btnGoLive.setVisibility(View.GONE);
            binding.btnTakeScreenshot.setVisibility(View.GONE);
        }
    }

    private void loadRecordings() {
        final int activeFilter = mediaFilter;
        mediaLoadExecutor.execute(() -> {
            List<RecordingsAdapter.RecordingItem> list = new ArrayList<>();
            if (activeFilter == 0 || activeFilter == 1) {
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
            }
            if (activeFilter == 0 || activeFilter == 2) {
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
            }
            list.sort((a, b) -> Long.compare(b.dateAddedSec, a.dateAddedSec));

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                adapter.submitList(list);
                binding.tvEmptyRecordings.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
                binding.btnSelectMode.setVisibility(!list.isEmpty() && !adapter.isSelectionMode() ? View.VISIBLE : View.GONE);
            });
        });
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

    private void updateSelectionUi(int selectedCount, int totalCount) {
        boolean inSelection = adapter.isSelectionMode();
        binding.selectionBar.setVisibility(inSelection ? View.VISIBLE : View.GONE);
        binding.normalHeaderRow.setVisibility(inSelection ? View.GONE : View.VISIBLE);
        if (!inSelection) {
            binding.btnSelectMode.setVisibility(totalCount > 0 ? View.VISIBLE : View.GONE);
            return;
        }
        binding.tvSelectionCount.setText(getString(R.string.selected_count_fmt, selectedCount));
        boolean hasSelection = selectedCount > 0;
        binding.btnShareSelected.setEnabled(hasSelection);
        binding.btnShareSelected.setAlpha(hasSelection ? 1.0f : 0.4f);
        binding.btnDeleteSelected.setEnabled(hasSelection);
        binding.btnDeleteSelected.setAlpha(hasSelection ? 1.0f : 0.4f);
        binding.btnSelectAll.setContentDescription(getString(
                adapter.areAllSelected() ? R.string.deselect_all : R.string.select_all
        ));
    }

    private void showItemPopupMenu(RecordingsAdapter.RecordingItem item, View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(0, 1, 0, R.string.open_item);
        popup.getMenu().add(0, 2, 1, R.string.share);
        if (item.isVideo) {
            popup.getMenu().add(0, 3, 2, R.string.crop_trim_video);
        }
        popup.getMenu().add(0, 4, 3, R.string.rename);
        popup.getMenu().add(0, 5, 4, R.string.details);
        popup.getMenu().add(0, 6, 5, R.string.delete);

        popup.setOnMenuItemClickListener(menuItem -> {
            int id = menuItem.getItemId();
            if (id == 1) {
                openMediaItem(item);
                return true;
            } else if (id == 2) {
                MediaFileHelper.shareSingle(this, item.uri, item.isVideo, getString(R.string.share));
                return true;
            } else if (id == 3) {
                Intent intent = new Intent(this, VideoTrimActivity.class);
                intent.putExtra(VideoTrimActivity.EXTRA_URI, item.uri);
                intent.putExtra(VideoTrimActivity.EXTRA_TITLE, item.displayName);
                startActivity(intent);
                return true;
            } else if (id == 4) {
                showRenameDialog(item);
                return true;
            } else if (id == 5) {
                showDetailsDialog(item);
                return true;
            } else if (id == 6) {
                confirmDeleteSingle(item);
                return true;
            }
            return false;
        });
        popup.show();
    }

    private void showRenameDialog(RecordingsAdapter.RecordingItem item) {
        String currentName = item.displayName != null ? item.displayName : "";
        int dotIdx = currentName.lastIndexOf('.');
        String baseName = dotIdx > 0 ? currentName.substring(0, dotIdx) : currentName;
        String extension = dotIdx > 0 ? currentName.substring(dotIdx) : "";

        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setHint(R.string.rename_hint);
        input.setText(baseName);
        input.setSelection(baseName.length());

        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad / 2, pad, pad / 2);

        new AlertDialog.Builder(this)
                .setTitle(R.string.rename_title)
                .setView(input)
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    String entered = input.getText().toString().trim();
                    if (entered.isEmpty()) {
                        return;
                    }
                    String targetName = entered.endsWith(extension) ? entered : (entered + extension);
                    if (MediaFileHelper.renameMediaItem(this, item.uri, targetName)) {
                        Toast.makeText(this, R.string.rename_success, Toast.LENGTH_SHORT).show();
                        loadRecordings();
                    } else {
                        Toast.makeText(this, R.string.rename_failed, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showDetailsDialog(RecordingsAdapter.RecordingItem item) {
        String details = MediaFileHelper.buildDetailsText(this, item);
        new AlertDialog.Builder(this)
                .setTitle(R.string.details_title)
                .setMessage(details)
                .setPositiveButton(R.string.ok, null)
                .show();
    }

    private void confirmDeleteSingle(RecordingsAdapter.RecordingItem item) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.delete_single_title)
                .setMessage(getString(R.string.delete_single_msg, item.displayName))
                .setPositiveButton(R.string.delete, (dialog, which) -> {
                    List<Uri> uris = new ArrayList<>();
                    uris.add(item.uri);
                    performDelete(uris);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void confirmDeleteMultiple() {
        List<Uri> selectedUris = adapter.getSelectedUris();
        if (selectedUris.isEmpty()) {
            return;
        }
        int count = selectedUris.size();
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.delete_multi_title, count))
                .setMessage(getString(R.string.delete_multi_msg, count))
                .setPositiveButton(R.string.delete, (dialog, which) -> performDelete(selectedUris))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void performDelete(List<Uri> uris) {
        MediaFileHelper.deleteMediaItems(this, uris, new MediaFileHelper.DeleteResultCallback() {
            @Override
            public void onDeleted(int deletedCount) {
                Toast.makeText(
                        MainActivity.this,
                        deletedCount > 1
                                ? getString(R.string.deleted_multi_toast, deletedCount)
                                : getString(R.string.deleted_single_toast),
                        Toast.LENGTH_SHORT
                ).show();
                adapter.exitSelectionMode();
                loadRecordings();
            }

            @Override
            public void onPermissionRequired(IntentSender intentSender) {
                deletePermissionLauncher.launch(new IntentSenderRequest.Builder(intentSender).build());
            }

            @Override
            public void onFailed() {
                Toast.makeText(MainActivity.this, R.string.delete_failed_toast, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void setupTextToVideoTab() {
        ttvPreviewTts = new TextToSpeech(getApplicationContext(), status -> {
            ttvPreviewReady = (status == TextToSpeech.SUCCESS);
            if (ttvPreviewReady && ttvPreviewTts != null) {
                ttvPreviewTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override
                    public void onStart(String utteranceId) {
                        if ("ttv_preview".equals(utteranceId)) {
                            runOnUiThread(() -> setPreviewSpeakingUi(true));
                        }
                    }

                    @Override
                    public void onDone(String utteranceId) {
                        if ("ttv_preview".equals(utteranceId)) {
                            runOnUiThread(() -> setPreviewSpeakingUi(false));
                        }
                    }

                    @Override
                    public void onError(String utteranceId) {
                        if ("ttv_preview".equals(utteranceId)) {
                            runOnUiThread(() -> setPreviewSpeakingUi(false));
                        }
                    }
                });
                // Pre-configure and warm up TTS engine so Preview Voice starts immediately
                preconfigurePreviewTts(true);
            }
        });

        binding.tabTextToVideo.rgTtvLanguage.setOnCheckedChangeListener((g, id) -> preconfigurePreviewTts(false));
        binding.tabTextToVideo.rgTtvSpeakingStyle.setOnCheckedChangeListener((g, id) -> preconfigurePreviewTts(false));

        binding.tabTextToVideo.btnTtvPickImage.setOnClickListener(v ->
                pickTtvImageLauncher.launch(new String[]{"image/*"}));

        binding.tabTextToVideo.btnTtvPickVideo.setOnClickListener(v ->
                pickTtvVideoLauncher.launch(new String[]{"video/*"}));

        binding.tabTextToVideo.btnTtvCropImage.setOnClickListener(v -> {
            if (ttvMediaUri != null && !ttvIsInputVideo) {
                int[] res = ImageTextVideoEncoder.getResolutionForPreset(getTtvResolutionPreset());
                ImageCropDialog.show(this, ttvMediaUri, res[0], res[1], croppedUri -> {
                    ttvMediaUri = croppedUri;
                    showTtvImagePreview(croppedUri);
                });
            }
        });

        binding.tabTextToVideo.btnTtvRecordVoice.setOnClickListener(v -> {
            if (ttvIsRecordingTone) {
                return;
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                micPermissionForToneLauncher.launch(Manifest.permission.RECORD_AUDIO);
            } else {
                recordUserVoiceTone();
            }
        });

        binding.tabTextToVideo.btnTtvPickAudio.setOnClickListener(v ->
                pickTtvAudioLauncher.launch(new String[]{"audio/*"}));

        binding.tabTextToVideo.sbTtvPitch.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                binding.tabTextToVideo.tvTtvPitchVal.setText(String.format(Locale.US, "%.2fx", getTtvPitch()));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        binding.tabTextToVideo.sbTtvSpeed.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                binding.tabTextToVideo.tvTtvSpeedVal.setText(String.format(Locale.US, "%.2fx", getTtvSpeed()));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        binding.tabTextToVideo.rgTtvAnimStyle.setOnCheckedChangeListener((group, checkedId) -> {
            if (!ttvIsInputVideo && ttvMediaUri != null) {
                startTtvImageAnimation();
            }
        });

        binding.tabTextToVideo.btnTtvPreviewVoice.setOnClickListener(v -> previewTtvVoice());
        binding.tabTextToVideo.btnTtvGenerate.setOnClickListener(v -> startTtvGeneration());
    }

    private void recordUserVoiceTone() {
        ttvIsRecordingTone = true;
        binding.tabTextToVideo.btnTtvRecordVoice.setEnabled(false);
        binding.tabTextToVideo.btnTtvRecordVoice.setText(R.string.recording_my_voice);
        binding.tabTextToVideo.tvTtvVoiceToneStatus.setText(R.string.recording_my_voice);

        VoiceToneAnalyzer.recordAndAnalyze(new VoiceToneAnalyzer.Callback() {
            @Override
            public void onResult(@NonNull VoiceToneAnalyzer.VoiceToneResult result) {
                runOnUiThread(() -> {
                    ttvIsRecordingTone = false;
                    binding.tabTextToVideo.btnTtvRecordVoice.setEnabled(true);
                    binding.tabTextToVideo.btnTtvRecordVoice.setText(R.string.record_my_voice);
                    applyDetectedVoiceTone(result);
                });
            }

            @Override
            public void onError(@NonNull String message) {
                runOnUiThread(() -> {
                    ttvIsRecordingTone = false;
                    binding.tabTextToVideo.btnTtvRecordVoice.setEnabled(true);
                    binding.tabTextToVideo.btnTtvRecordVoice.setText(R.string.record_my_voice);
                    binding.tabTextToVideo.tvTtvVoiceToneStatus.setText(message);
                    Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void analyzeUserAudioFile(@NonNull Uri audioUri) {
        binding.tabTextToVideo.tvTtvVoiceToneStatus.setText("Analyzing your voice audio...");
        VoiceToneAnalyzer.analyzeAudioUri(this, audioUri, new VoiceToneAnalyzer.Callback() {
            @Override
            public void onResult(@NonNull VoiceToneAnalyzer.VoiceToneResult result) {
                runOnUiThread(() -> applyDetectedVoiceTone(result));
            }

            @Override
            public void onError(@NonNull String message) {
                runOnUiThread(() -> {
                    binding.tabTextToVideo.tvTtvVoiceToneStatus.setText(message);
                    Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void applyDetectedVoiceTone(@NonNull VoiceToneAnalyzer.VoiceToneResult result) {
        int progress = Math.max(0, Math.min(24, Math.round((result.ttsPitch - 0.88f) * 100f)));
        binding.tabTextToVideo.sbTtvPitch.setProgress(progress);
        String toneLabel = String.format(
                Locale.US,
                "Detected your voice tone: %.0f Hz (Pitch %.2fx)",
                result.pitchHz,
                result.ttsPitch
        );
        binding.tabTextToVideo.tvTtvVoiceToneStatus.setText(toneLabel);
    }

    private void showTtvImagePreview(@NonNull Uri uri) {
        if (binding.tabTextToVideo.vvTtvPreview.isPlaying()) {
            binding.tabTextToVideo.vvTtvPreview.stopPlayback();
        }
        binding.tabTextToVideo.vvTtvPreview.setVisibility(View.GONE);
        binding.tabTextToVideo.tvTtvPlaceholder.setVisibility(View.GONE);
        binding.tabTextToVideo.ivTtvPreview.setVisibility(View.VISIBLE);
        binding.tabTextToVideo.ttvAnimSection.setVisibility(View.VISIBLE);
        binding.tabTextToVideo.btnTtvCropImage.setVisibility(View.VISIBLE);

        try {
            ImageDecoder.Source source = ImageDecoder.createSource(getContentResolver(), uri);
            Drawable drawable = ImageDecoder.decodeDrawable(source);
            binding.tabTextToVideo.ivTtvPreview.setImageDrawable(drawable);
            if (drawable instanceof AnimatedImageDrawable) {
                ((AnimatedImageDrawable) drawable).start();
            }
        } catch (Exception e) {
            binding.tabTextToVideo.ivTtvPreview.setImageURI(uri);
        }
        startTtvImageAnimation();
    }

    private void showTtvVideoPreview(@NonNull Uri uri) {
        if (ttvPreviewAnimator != null) {
            ttvPreviewAnimator.cancel();
        }
        binding.tabTextToVideo.ivTtvPreview.setVisibility(View.GONE);
        binding.tabTextToVideo.tvTtvPlaceholder.setVisibility(View.GONE);
        binding.tabTextToVideo.ttvAnimSection.setVisibility(View.GONE);
        binding.tabTextToVideo.btnTtvCropImage.setVisibility(View.GONE);
        binding.tabTextToVideo.vvTtvPreview.setVisibility(View.VISIBLE);

        binding.tabTextToVideo.vvTtvPreview.setVideoURI(uri);
        binding.tabTextToVideo.vvTtvPreview.setOnPreparedListener(mp -> {
            mp.setLooping(true);
            mp.setVolume(0f, 0f);
            binding.tabTextToVideo.vvTtvPreview.start();
        });
        binding.tabTextToVideo.vvTtvPreview.setOnErrorListener((mp, what, extra) -> {
            Toast.makeText(this, "Unable to preview selected video", Toast.LENGTH_SHORT).show();
            return true;
        });
    }

    private void startTtvImageAnimation() {
        if (ttvMediaUri == null || ttvIsInputVideo) {
            return;
        }
        if (ttvPreviewAnimator != null) {
            ttvPreviewAnimator.cancel();
        }
        int style = getTtvAnimStyle();
        ttvPreviewAnimator = ValueAnimator.ofFloat(0f, 1f);
        ttvPreviewAnimator.setDuration(3500L);
        ttvPreviewAnimator.setRepeatCount(ValueAnimator.INFINITE);
        ttvPreviewAnimator.setInterpolator(new LinearInterpolator());
        ttvPreviewAnimator.addUpdateListener(anim -> {
            float t = (float) anim.getAnimatedValue();
            double angle = t * Math.PI * 2.0;
            if (style == ImageTextVideoEncoder.ANIM_PULSE) {
                float scale = 1.06f + 0.07f * (float) ((Math.sin(angle * 2.0) + 1.0) * 0.5);
                binding.tabTextToVideo.ivTtvPreview.setScaleX(scale);
                binding.tabTextToVideo.ivTtvPreview.setScaleY(scale);
                binding.tabTextToVideo.ivTtvPreview.setTranslationX(0f);
                binding.tabTextToVideo.ivTtvPreview.setTranslationY(0f);
            } else if (style == ImageTextVideoEncoder.ANIM_BOUNCE) {
                binding.tabTextToVideo.ivTtvPreview.setScaleX(1.12f);
                binding.tabTextToVideo.ivTtvPreview.setScaleY(1.12f);
                binding.tabTextToVideo.ivTtvPreview.setTranslationX((float) (18.0 * Math.sin(angle)));
                binding.tabTextToVideo.ivTtvPreview.setTranslationY((float) (14.0 * Math.abs(Math.cos(angle))));
            } else {
                float scale = 1.05f + 0.11f * (float) ((1.0 - Math.cos(angle)) * 0.5);
                binding.tabTextToVideo.ivTtvPreview.setScaleX(scale);
                binding.tabTextToVideo.ivTtvPreview.setScaleY(scale);
                binding.tabTextToVideo.ivTtvPreview.setTranslationX((float) (14.0 * Math.sin(angle)));
                binding.tabTextToVideo.ivTtvPreview.setTranslationY((float) (10.0 * Math.cos(angle)));
            }
        });
        ttvPreviewAnimator.start();
    }

    private void preconfigurePreviewTts(boolean warmup) {
        if (!ttvPreviewReady || ttvPreviewTts == null) {
            return;
        }
        ImageTextVideoEncoder.configureTtsWithStyle(
                ttvPreviewTts, getTtvLanguageCode(), getTtvPitch(), getTtvSpeed(), getTtvSpeakingStyle());
        if (warmup) {
            ttvPreviewTts.playSilentUtterance(10, TextToSpeech.QUEUE_ADD, "warmup");
        }
    }

    private void previewTtvVoice() {
        if (!ttvPreviewReady || ttvPreviewTts == null) {
            Toast.makeText(this, R.string.tts_not_ready, Toast.LENGTH_SHORT).show();
            return;
        }
        if (ttvIsSpeakingPreview) {
            ttvPreviewTts.stop();
            setPreviewSpeakingUi(false);
            return;
        }
        String text = binding.tabTextToVideo.etTtvSpokenText.getText() != null
                ? binding.tabTextToVideo.etTtvSpokenText.getText().toString().trim()
                : "";
        int langCode = getTtvLanguageCode();
        if (text.isEmpty()) {
            text = getString(langCode == ImageTextVideoEncoder.LANG_HI_IN
                    ? R.string.sample_voice_hindi
                    : R.string.sample_voice_text);
        }
        int style = getTtvSpeakingStyle();
        setPreviewSpeakingUi(true);
        ttvPreviewTts.setPitch(Math.max(0.88f, Math.min(1.12f, getTtvPitch())));
        ttvPreviewTts.setSpeechRate(Math.max(0.82f, Math.min(1.15f, getTtvSpeed())));
        ttvPreviewTts.speak(
                ImageTextVideoEncoder.formatSpeechTextForStyle(text, style),
                TextToSpeech.QUEUE_FLUSH,
                null,
                "ttv_preview"
        );
    }

    private void setPreviewSpeakingUi(boolean speaking) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        ttvIsSpeakingPreview = speaking;
        binding.tabTextToVideo.btnTtvPreviewVoice.setIconResource(
                speaking ? R.drawable.ic_volume_up : R.drawable.ic_play
        );
        binding.tabTextToVideo.btnTtvPreviewVoice.setText(
                speaking ? R.string.speaking_preview_tap_stop : R.string.preview_voice
        );
    }

    private void startTtvGeneration() {
        if (ttvIsGenerating) {
            return;
        }
        if (ttvMediaUri == null) {
            Toast.makeText(this, R.string.please_pick_image, Toast.LENGTH_SHORT).show();
            return;
        }
        String text = binding.tabTextToVideo.etTtvSpokenText.getText() != null
                ? binding.tabTextToVideo.etTtvSpokenText.getText().toString().trim()
                : "";
        if (text.isEmpty()) {
            Toast.makeText(this, R.string.please_enter_text, Toast.LENGTH_SHORT).show();
            return;
        }

        if (ttvPreviewTts != null) {
            ttvPreviewTts.stop();
        }
        setTtvGeneratingState(true);
        ImageTextVideoEncoder.generateVideo(
                this,
                ttvMediaUri,
                ttvIsInputVideo,
                text,
                getTtvLanguageCode(),
                getTtvPitch(),
                getTtvSpeed(),
                getTtvSpeakingStyle(),
                getTtvAnimStyle(),
                getTtvResolutionPreset(),
                binding.tabTextToVideo.cbTtvCaptions.isChecked(),
                new ImageTextVideoEncoder.Callback() {
                    @Override
                    public void onProgress(int percent, @NonNull String status) {
                        runOnUiThread(() -> {
                            binding.tabTextToVideo.ttvProgressBar.setProgress(percent);
                            binding.tabTextToVideo.tvTtvProgressStatus.setText(status);
                        });
                    }

                    @Override
                    public void onSuccess(@NonNull Uri outputUri, @NonNull String displayName) {
                        runOnUiThread(() -> {
                            setTtvGeneratingState(false);
                            Toast.makeText(MainActivity.this, R.string.video_generated_toast, Toast.LENGTH_LONG).show();
                            loadRecordings();
                            Intent intent = new Intent(MainActivity.this, VideoPlayerActivity.class);
                            intent.putExtra(VideoPlayerActivity.EXTRA_URI, outputUri);
                            intent.putExtra(VideoPlayerActivity.EXTRA_TITLE, displayName);
                            startActivity(intent);
                        });
                    }

                    @Override
                    public void onError(@NonNull String message) {
                        runOnUiThread(() -> {
                            setTtvGeneratingState(false);
                            Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                        });
                    }
                }
        );
    }

    private void setTtvGeneratingState(boolean generating) {
        ttvIsGenerating = generating;
        binding.tabTextToVideo.btnTtvGenerate.setEnabled(!generating);
        binding.tabTextToVideo.btnTtvPickImage.setEnabled(!generating);
        binding.tabTextToVideo.btnTtvPickVideo.setEnabled(!generating);
        binding.tabTextToVideo.btnTtvPreviewVoice.setEnabled(!generating);
        binding.tabTextToVideo.ttvProgressContainer.setVisibility(generating ? View.VISIBLE : View.GONE);
        if (generating) {
            binding.tabTextToVideo.ttvProgressBar.setProgress(0);
            binding.tabTextToVideo.tvTtvProgressStatus.setText(R.string.generating_video);
        }
    }

    private int getTtvLanguageCode() {
        return binding.tabTextToVideo.rbLangHiIn.isChecked()
                ? ImageTextVideoEncoder.LANG_HI_IN
                : ImageTextVideoEncoder.LANG_EN_IN;
    }

    private float getTtvPitch() {
        return 0.88f + (binding.tabTextToVideo.sbTtvPitch.getProgress() * 0.01f);
    }

    private float getTtvSpeed() {
        return 0.82f + (binding.tabTextToVideo.sbTtvSpeed.getProgress() * 0.01f);
    }

    private int getTtvSpeakingStyle() {
        if (binding.tabTextToVideo.rbStyleNews.isChecked()) {
            return ImageTextVideoEncoder.STYLE_NEWS;
        }
        if (binding.tabTextToVideo.rbStyleSong.isChecked()) {
            return ImageTextVideoEncoder.STYLE_SONG;
        }
        if (binding.tabTextToVideo.rbStyleStory.isChecked()) {
            return ImageTextVideoEncoder.STYLE_STORY;
        }
        return ImageTextVideoEncoder.STYLE_INFO;
    }

    private int getTtvResolutionPreset() {
        if (binding.tabTextToVideo.rbResLandscape.isChecked()) {
            return ImageTextVideoEncoder.RES_LANDSCAPE_16_9;
        }
        if (binding.tabTextToVideo.rbResSquare.isChecked()) {
            return ImageTextVideoEncoder.RES_SQUARE_1_1;
        }
        return ImageTextVideoEncoder.RES_PORTRAIT_9_16;
    }

    private int getTtvAnimStyle() {
        if (binding.tabTextToVideo.rbTtvPulse.isChecked()) {
            return ImageTextVideoEncoder.ANIM_PULSE;
        }
        if (binding.tabTextToVideo.rbTtvBounce.isChecked()) {
            return ImageTextVideoEncoder.ANIM_BOUNCE;
        }
        return ImageTextVideoEncoder.ANIM_ZOOM_PAN;
    }

    private void handleVoiceCommand(String cmd) {
        com.example.screenrecorder.recorder.LocalContentAiHelper.recordSessionUsage(this, cmd.contains("live"), true);
        if (cmd.contains("stop")) {
            Intent stopIntent = new Intent(this, ScreenRecordService.class);
            stopIntent.setAction(ScreenRecordService.ACTION_STOP);
            startService(stopIntent);
        } else if (cmd.contains("record") || cmd.contains("start")) {
            binding.btnRecordToggle.performClick();
        } else if (cmd.contains("video") || cmd.contains("text")) {
            startActivity(new Intent(this, ImageTextToVideoActivity.class));
        } else if (cmd.contains("setting")) {
            startActivity(new Intent(this, SettingsActivity.class));
        } else {
            Toast.makeText(this, "Heard: \"" + cmd + "\" (try: start recording, stop, text to video, settings)", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (voiceHelper != null) voiceHelper.destroy();
        mediaLoadExecutor.shutdownNow();
        if (ttvPreviewAnimator != null) {
            ttvPreviewAnimator.cancel();
            ttvPreviewAnimator = null;
        }
        if (ttvPreviewTts != null) {
            ttvPreviewTts.stop();
            ttvPreviewTts.shutdown();
            ttvPreviewTts = null;
        }
    }
}
