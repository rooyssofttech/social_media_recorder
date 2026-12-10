package com.example.screenrecorder;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.screenrecorder.databinding.ActivityImageViewerBinding;

public class ImageViewerActivity extends AppCompatActivity {

    public static final String EXTRA_URI = "extra_uri";
    public static final String EXTRA_TITLE = "extra_title";

    private ActivityImageViewerBinding binding;
    private Uri imageUri;
    private float scaleFactor = 1.0f;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase));
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityImageViewerBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        imageUri = getIntent().getParcelableExtra(EXTRA_URI);
        if (imageUri == null) {
            imageUri = getIntent().getData();
        }
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        if (title != null && !title.isEmpty()) {
            binding.toolbar.setTitle(title);
        }

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.btnShare.setOnClickListener(v -> shareImage());

        if (imageUri == null) {
            Toast.makeText(this, "Unable to open image", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        binding.imageView.setImageURI(imageUri);

        ScaleGestureDetector scaleDetector = new ScaleGestureDetector(
                this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(ScaleGestureDetector detector) {
                        scaleFactor = Math.max(1.0f, Math.min(4.0f, scaleFactor * detector.getScaleFactor()));
                        binding.imageView.setScaleX(scaleFactor);
                        binding.imageView.setScaleY(scaleFactor);
                        return true;
                    }
                }
        );

        GestureDetector gestureDetector = new GestureDetector(
                this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        scaleFactor = (scaleFactor > 1.2f) ? 1.0f : 2.0f;
                        binding.imageView.animate().scaleX(scaleFactor).scaleY(scaleFactor).setDuration(180).start();
                        return true;
                    }
                }
        );

        binding.imageView.setOnTouchListener((v, event) -> {
            scaleDetector.onTouchEvent(event);
            gestureDetector.onTouchEvent(event);
            return true;
        });
    }

    private void shareImage() {
        if (imageUri == null) {
            return;
        }
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("image/png");
        share.putExtra(Intent.EXTRA_STREAM, imageUri);
        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(share, getString(R.string.share)));
    }
}
