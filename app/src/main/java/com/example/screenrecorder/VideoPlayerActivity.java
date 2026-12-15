package com.example.screenrecorder;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.net.Uri;
import android.os.Bundle;
import android.widget.MediaController;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.example.screenrecorder.databinding.ActivityVideoPlayerBinding;

import java.util.Collections;

public class VideoPlayerActivity extends AppCompatActivity {

    public static final String EXTRA_URI = "extra_uri";
    public static final String EXTRA_TITLE = "extra_title";

    private ActivityVideoPlayerBinding binding;
    private Uri videoUri;

    private final ActivityResultLauncher<IntentSenderRequest> deletePermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK) {
                    Toast.makeText(this, R.string.deleted_single_toast, Toast.LENGTH_SHORT).show();
                    finish();
                } else {
                    Toast.makeText(this, R.string.delete_failed_toast, Toast.LENGTH_SHORT).show();
                }
            });

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityVideoPlayerBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        videoUri = getIntent().getParcelableExtra(EXTRA_URI);
        if (videoUri == null) {
            videoUri = getIntent().getData();
        }
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        if (title != null && !title.isEmpty()) {
            binding.toolbar.setTitle(title);
        }

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.btnTrimCrop.setOnClickListener(v -> openCropTrim());
        binding.btnShare.setOnClickListener(v -> shareVideo());
        binding.btnDelete.setOnClickListener(v -> confirmDeleteVideo());

        if (videoUri == null) {
            Toast.makeText(this, "Unable to open video", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        MediaController controller = new MediaController(this);
        controller.setAnchorView(binding.videoView);
        binding.videoView.setMediaController(controller);
        binding.videoView.setVideoURI(videoUri);
        binding.videoView.setOnPreparedListener(mp -> {
            mp.setLooping(false);
            binding.videoView.start();
        });
        binding.videoView.setOnErrorListener((mp, what, extra) -> {
            Toast.makeText(this, "Cannot play this video", Toast.LENGTH_SHORT).show();
            return true;
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (binding.videoView.isPlaying()) {
            binding.videoView.pause();
        }
    }

    private void openCropTrim() {
        if (videoUri == null) {
            return;
        }
        if (binding.videoView.isPlaying()) {
            binding.videoView.pause();
        }
        Intent intent = new Intent(this, VideoTrimActivity.class);
        intent.putExtra(VideoTrimActivity.EXTRA_URI, videoUri);
        intent.putExtra(VideoTrimActivity.EXTRA_TITLE,
                binding.toolbar.getTitle() != null ? binding.toolbar.getTitle().toString() : "");
        startActivity(intent);
    }

    private void shareVideo() {
        if (videoUri == null) {
            return;
        }
        MediaFileHelper.shareSingle(this, videoUri, true, getString(R.string.share));
    }

    private void confirmDeleteVideo() {
        if (videoUri == null) {
            return;
        }
        if (binding.videoView.isPlaying()) {
            binding.videoView.pause();
        }
        String title = binding.toolbar.getTitle() != null
                ? binding.toolbar.getTitle().toString()
                : getString(R.string.recent_recordings);
        new AlertDialog.Builder(this)
                .setTitle(R.string.delete_single_title)
                .setMessage(getString(R.string.delete_single_msg, title))
                .setPositiveButton(R.string.delete, (dialog, which) ->
                        MediaFileHelper.deleteMediaItems(
                                this,
                                Collections.singletonList(videoUri),
                                new MediaFileHelper.DeleteResultCallback() {
                                    @Override
                                    public void onDeleted(int deletedCount) {
                                        Toast.makeText(VideoPlayerActivity.this, R.string.deleted_single_toast, Toast.LENGTH_SHORT).show();
                                        finish();
                                    }

                                    @Override
                                    public void onPermissionRequired(IntentSender intentSender) {
                                        deletePermissionLauncher.launch(new IntentSenderRequest.Builder(intentSender).build());
                                    }

                                    @Override
                                    public void onFailed() {
                                        Toast.makeText(VideoPlayerActivity.this, R.string.delete_failed_toast, Toast.LENGTH_SHORT).show();
                                    }
                                }))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
