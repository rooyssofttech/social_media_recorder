package com.example.screenrecorder;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.IntentSender;
import android.net.Uri;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.example.screenrecorder.databinding.ActivityImageViewerBinding;

import java.util.Collections;

public class ImageViewerActivity extends AppCompatActivity {

    public static final String EXTRA_URI = "extra_uri";
    public static final String EXTRA_TITLE = "extra_title";

    private ActivityImageViewerBinding binding;
    private Uri imageUri;
    private float scaleFactor = 1.0f;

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
        binding.btnDelete.setOnClickListener(v -> confirmDeleteImage());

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
        MediaFileHelper.shareSingle(this, imageUri, false, getString(R.string.share));
    }

    private void confirmDeleteImage() {
        if (imageUri == null) {
            return;
        }
        String title = binding.toolbar.getTitle() != null
                ? binding.toolbar.getTitle().toString()
                : getString(R.string.screenshot);
        new AlertDialog.Builder(this)
                .setTitle(R.string.delete_single_title)
                .setMessage(getString(R.string.delete_single_msg, title))
                .setPositiveButton(R.string.delete, (dialog, which) ->
                        MediaFileHelper.deleteMediaItems(
                                this,
                                Collections.singletonList(imageUri),
                                new MediaFileHelper.DeleteResultCallback() {
                                    @Override
                                    public void onDeleted(int deletedCount) {
                                        Toast.makeText(ImageViewerActivity.this, R.string.deleted_single_toast, Toast.LENGTH_SHORT).show();
                                        finish();
                                    }

                                    @Override
                                    public void onPermissionRequired(IntentSender intentSender) {
                                        deletePermissionLauncher.launch(new IntentSenderRequest.Builder(intentSender).build());
                                    }

                                    @Override
                                    public void onFailed() {
                                        Toast.makeText(ImageViewerActivity.this, R.string.delete_failed_toast, Toast.LENGTH_SHORT).show();
                                    }
                                }))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
