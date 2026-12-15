package com.example.screenrecorder;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.graphics.ImageDecoder;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.example.screenrecorder.databinding.ActivityImageTextToVideoBinding;
import com.example.screenrecorder.recorder.ImageTextVideoEncoder;

public class ImageTextToVideoActivity extends AppCompatActivity {

    private ActivityImageTextToVideoBinding binding;
    private Uri selectedImageUri;
    private TextToSpeech previewTts;
    private boolean previewTtsReady = false;
    private ValueAnimator previewAnimator;
    private boolean isGenerating = false;

    private final ActivityResultLauncher<String[]> pickImageLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    try {
                        getContentResolver().takePersistableUriPermission(
                                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                        );
                    } catch (Exception ignored) {
                    }
                    selectedImageUri = uri;
                    loadAnimatedPreview(uri);
                }
            });

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityImageTextToVideoBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        previewTts = new TextToSpeech(getApplicationContext(), status ->
                previewTtsReady = (status == TextToSpeech.SUCCESS));

        binding.btnPickImage.setOnClickListener(v ->
                pickImageLauncher.launch(new String[]{"image/*"}));

        binding.btnPreviewVoice.setOnClickListener(v -> previewVoice());

        binding.rgAnimStyle.setOnCheckedChangeListener((group, checkedId) -> startGifLikePreviewLoop());

        binding.btnGenerateVideo.setOnClickListener(v -> startGeneration());
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (previewAnimator != null) {
            previewAnimator.cancel();
            previewAnimator = null;
        }
        if (previewTts != null) {
            previewTts.stop();
            previewTts.shutdown();
            previewTts = null;
        }
    }

    private void loadAnimatedPreview(@NonNull Uri uri) {
        binding.tvImagePlaceholder.setVisibility(View.GONE);
        try {
            ImageDecoder.Source source = ImageDecoder.createSource(getContentResolver(), uri);
            Drawable drawable = ImageDecoder.decodeDrawable(source);
            binding.ivPreview.setImageDrawable(drawable);
            if (drawable instanceof AnimatedImageDrawable) {
                ((AnimatedImageDrawable) drawable).start();
            }
        } catch (Exception e) {
            binding.ivPreview.setImageURI(uri);
        }
        startGifLikePreviewLoop();
    }

    private void startGifLikePreviewLoop() {
        if (selectedImageUri == null) {
            return;
        }
        if (previewAnimator != null) {
            previewAnimator.cancel();
        }
        int style = getSelectedAnimStyle();
        previewAnimator = ValueAnimator.ofFloat(0f, 1f);
        previewAnimator.setDuration(3500L);
        previewAnimator.setRepeatCount(ValueAnimator.INFINITE);
        previewAnimator.setInterpolator(new LinearInterpolator());
        previewAnimator.addUpdateListener(anim -> {
            float t = (float) anim.getAnimatedValue();
            double angle = t * Math.PI * 2.0;
            if (style == ImageTextVideoEncoder.ANIM_PULSE) {
                float scale = 1.06f + 0.07f * (float) ((Math.sin(angle * 2.0) + 1.0) * 0.5);
                binding.ivPreview.setScaleX(scale);
                binding.ivPreview.setScaleY(scale);
                binding.ivPreview.setTranslationX(0f);
                binding.ivPreview.setTranslationY(0f);
            } else if (style == ImageTextVideoEncoder.ANIM_BOUNCE) {
                binding.ivPreview.setScaleX(1.12f);
                binding.ivPreview.setScaleY(1.12f);
                binding.ivPreview.setTranslationX((float) (18.0 * Math.sin(angle)));
                binding.ivPreview.setTranslationY((float) (14.0 * Math.abs(Math.cos(angle))));
            } else {
                float scale = 1.05f + 0.11f * (float) ((1.0 - Math.cos(angle)) * 0.5);
                binding.ivPreview.setScaleX(scale);
                binding.ivPreview.setScaleY(scale);
                binding.ivPreview.setTranslationX((float) (14.0 * Math.sin(angle)));
                binding.ivPreview.setTranslationY((float) (10.0 * Math.cos(angle)));
            }
        });
        previewAnimator.start();
    }

    private void previewVoice() {
        String text = binding.etSpokenText.getText() != null
                ? binding.etSpokenText.getText().toString().trim()
                : "";
        if (text.isEmpty()) {
            text = getString(R.string.sample_voice_text);
        }
        if (!previewTtsReady || previewTts == null) {
            Toast.makeText(this, R.string.tts_not_ready, Toast.LENGTH_SHORT).show();
            return;
        }
        ImageTextVideoEncoder.configureTtsVoice(previewTts, ImageTextVideoEncoder.LANG_EN_IN, getSelectedVoiceGender());
        previewTts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "preview_utterance");
    }

    private void startGeneration() {
        if (isGenerating) {
            return;
        }
        if (selectedImageUri == null) {
            Toast.makeText(this, R.string.please_pick_image, Toast.LENGTH_SHORT).show();
            return;
        }
        String text = binding.etSpokenText.getText() != null
                ? binding.etSpokenText.getText().toString().trim()
                : "";
        if (text.isEmpty()) {
            Toast.makeText(this, R.string.please_enter_text, Toast.LENGTH_SHORT).show();
            return;
        }

        if (previewTts != null) {
            previewTts.stop();
        }

        setGeneratingState(true);
        float pitch = (getSelectedVoiceGender() == ImageTextVideoEncoder.VOICE_MALE) ? 0.88f : 1.12f;
        ImageTextVideoEncoder.generateVideo(
                this,
                selectedImageUri,
                false,
                text,
                ImageTextVideoEncoder.LANG_EN_IN,
                pitch,
                0.95f,
                ImageTextVideoEncoder.STYLE_INFO,
                getSelectedAnimStyle(),
                ImageTextVideoEncoder.RES_PORTRAIT_9_16,
                true,
                new ImageTextVideoEncoder.Callback() {
                    @Override
                    public void onProgress(int percent, @NonNull String status) {
                        runOnUiThread(() -> {
                            binding.progressBar.setProgress(percent);
                            binding.tvProgressStatus.setText(status);
                        });
                    }

                    @Override
                    public void onSuccess(@NonNull Uri outputUri, @NonNull String displayName) {
                        runOnUiThread(() -> {
                            setGeneratingState(false);
                            Toast.makeText(ImageTextToVideoActivity.this, R.string.video_generated_toast, Toast.LENGTH_LONG).show();
                            Intent intent = new Intent(ImageTextToVideoActivity.this, VideoPlayerActivity.class);
                            intent.putExtra(VideoPlayerActivity.EXTRA_URI, outputUri);
                            intent.putExtra(VideoPlayerActivity.EXTRA_TITLE, displayName);
                            startActivity(intent);
                        });
                    }

                    @Override
                    public void onError(@NonNull String message) {
                        runOnUiThread(() -> {
                            setGeneratingState(false);
                            Toast.makeText(ImageTextToVideoActivity.this, message, Toast.LENGTH_LONG).show();
                        });
                    }
                }
        );
    }

    private void setGeneratingState(boolean generating) {
        isGenerating = generating;
        binding.btnGenerateVideo.setEnabled(!generating);
        binding.btnPickImage.setEnabled(!generating);
        binding.btnPreviewVoice.setEnabled(!generating);
        binding.progressContainer.setVisibility(generating ? View.VISIBLE : View.GONE);
        if (generating) {
            binding.progressBar.setProgress(0);
            binding.tvProgressStatus.setText(R.string.generating_video);
        }
    }

    private int getSelectedVoiceGender() {
        return binding.rbMale.isChecked()
                ? ImageTextVideoEncoder.VOICE_MALE
                : ImageTextVideoEncoder.VOICE_FEMALE;
    }

    private int getSelectedAnimStyle() {
        if (binding.rbAnimPulse.isChecked()) {
            return ImageTextVideoEncoder.ANIM_PULSE;
        }
        if (binding.rbAnimBounce.isChecked()) {
            return ImageTextVideoEncoder.ANIM_BOUNCE;
        }
        return ImageTextVideoEncoder.ANIM_ZOOM_PAN;
    }
}
