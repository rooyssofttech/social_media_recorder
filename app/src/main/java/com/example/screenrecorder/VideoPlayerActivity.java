package com.example.screenrecorder;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.MediaController;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.screenrecorder.databinding.ActivityVideoPlayerBinding;

public class VideoPlayerActivity extends AppCompatActivity {

    public static final String EXTRA_URI = "extra_uri";
    public static final String EXTRA_TITLE = "extra_title";

    private ActivityVideoPlayerBinding binding;
    private Uri videoUri;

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
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("video/mp4");
        share.putExtra(Intent.EXTRA_STREAM, videoUri);
        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(share, getString(R.string.share)));
    }
}
