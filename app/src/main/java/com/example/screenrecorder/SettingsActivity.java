package com.example.screenrecorder;

import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.ArrayAdapter;
import android.widget.SeekBar;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.screenrecorder.databinding.ActivitySettingsBinding;
import com.example.screenrecorder.settings.WatermarkSettings;

public class SettingsActivity extends AppCompatActivity {

    private ActivitySettingsBinding binding;
    private WatermarkSettings settings;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivitySettingsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        settings = new WatermarkSettings(this);

        setSupportActionBar(binding.settingsToolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        binding.settingsToolbar.setNavigationOnClickListener(v -> finish());

        setupPositionSpinner();
        loadCurrentSettings();
        setupLivePreviewListeners();

        binding.btnSaveSettings.setOnClickListener(v -> {
            saveSettings();
            Toast.makeText(this, R.string.settings_saved, Toast.LENGTH_SHORT).show();
            finish();
        });
    }

    private void setupPositionSpinner() {
        String[] positions = {
                getString(R.string.pos_top_left),
                getString(R.string.pos_top_right),
                getString(R.string.pos_bottom_left),
                getString(R.string.pos_bottom_right),
                getString(R.string.pos_center)
        };
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_dropdown_item, positions);
        binding.spinnerPosition.setAdapter(adapter);
    }

    private void loadCurrentSettings() {
        binding.switchWatermark.setChecked(settings.isWatermarkEnabled());
        binding.etWatermarkText.setText(settings.getWatermarkText());
        binding.spinnerPosition.setSelection(settings.getWatermarkPosition());

        int size = settings.getWatermarkSize();
        binding.seekSize.setProgress(size - 12);
        binding.tvSizeLabel.setText(getString(R.string.watermark_size) + ": " + size + "sp");

        int opacity = settings.getWatermarkOpacity();
        binding.seekOpacity.setProgress(opacity - 15);
        binding.tvOpacityLabel.setText(getString(R.string.watermark_opacity) + ": " + opacity + "%");

        int color = settings.getWatermarkColor();
        if (color == Color.YELLOW || color == 0xFFFFD54F) {
            binding.rbColorYellow.setChecked(true);
        } else if (color == 0xFF4FC3F7) {
            binding.rbColorCyan.setChecked(true);
        } else if (color == 0xFFFF5252) {
            binding.rbColorRed.setChecked(true);
        } else {
            binding.rbColorWhite.setChecked(true);
        }

        switch (settings.getAudioMode()) {
            case WatermarkSettings.AUDIO_INTERNAL_AND_MIC:
                binding.rbAudioInternalMic.setChecked(true);
                break;
            case WatermarkSettings.AUDIO_MIC:
                binding.rbAudioMic.setChecked(true);
                break;
            case WatermarkSettings.AUDIO_NONE:
                binding.rbAudioNone.setChecked(true);
                break;
            case WatermarkSettings.AUDIO_INTERNAL:
            default:
                binding.rbAudioInternal.setChecked(true);
                break;
        }

        if (settings.getVideoQuality() == WatermarkSettings.QUALITY_720P) {
            binding.rbQuality720.setChecked(true);
        } else {
            binding.rbQuality1080.setChecked(true);
        }

        binding.switchCreatorTransform.setChecked(settings.isCreatorTransformEnabled());
        binding.switchMirrorVideo.setChecked(settings.isMirrorVideoEnabled());

        updatePreview();
    }

    private void setupLivePreviewListeners() {
        binding.switchWatermark.setOnCheckedChangeListener((buttonView, isChecked) -> updatePreview());

        binding.etWatermarkText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                updatePreview();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        binding.seekSize.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int size = progress + 12;
                binding.tvSizeLabel.setText(getString(R.string.watermark_size) + ": " + size + "sp");
                updatePreview();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        binding.seekOpacity.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int opacity = progress + 15;
                binding.tvOpacityLabel.setText(getString(R.string.watermark_opacity) + ": " + opacity + "%");
                updatePreview();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        binding.rgColor.setOnCheckedChangeListener((group, checkedId) -> updatePreview());
    }

    private int getSelectedColor() {
        int checkedId = binding.rgColor.getCheckedRadioButtonId();
        if (checkedId == R.id.rbColorYellow) {
            return 0xFFFFD54F;
        } else if (checkedId == R.id.rbColorCyan) {
            return 0xFF4FC3F7;
        } else if (checkedId == R.id.rbColorRed) {
            return 0xFFFF5252;
        }
        return Color.WHITE;
    }

    private void updatePreview() {
        boolean enabled = binding.switchWatermark.isChecked();
        String text = binding.etWatermarkText.getText() != null
                ? binding.etWatermarkText.getText().toString().trim()
                : "";
        if (!enabled || text.isEmpty()) {
            binding.tvWatermarkPreview.setText("Watermark Disabled");
            binding.tvWatermarkPreview.setAlpha(0.35f);
            binding.tvWatermarkPreview.setTextColor(Color.GRAY);
            binding.tvWatermarkPreview.setTextSize(14f);
            return;
        }

        int size = binding.seekSize.getProgress() + 12;
        int opacity = binding.seekOpacity.getProgress() + 15;
        binding.tvWatermarkPreview.setText(text);
        binding.tvWatermarkPreview.setTextSize(Math.min(24f, size * 0.8f));
        binding.tvWatermarkPreview.setTextColor(getSelectedColor());
        binding.tvWatermarkPreview.setAlpha(opacity / 100.0f);
    }

    private void saveSettings() {
        settings.setWatermarkEnabled(binding.switchWatermark.isChecked());
        String text = binding.etWatermarkText.getText() != null
                ? binding.etWatermarkText.getText().toString()
                : "";
        settings.setWatermarkText(text);
        settings.setWatermarkPosition(binding.spinnerPosition.getSelectedItemPosition());
        settings.setWatermarkSize(binding.seekSize.getProgress() + 12);
        settings.setWatermarkOpacity(binding.seekOpacity.getProgress() + 15);
        settings.setWatermarkColor(getSelectedColor());

        int audioChecked = binding.rgAudioMode.getCheckedRadioButtonId();
        if (audioChecked == R.id.rbAudioInternalMic) {
            settings.setAudioMode(WatermarkSettings.AUDIO_INTERNAL_AND_MIC);
        } else if (audioChecked == R.id.rbAudioMic) {
            settings.setAudioMode(WatermarkSettings.AUDIO_MIC);
        } else if (audioChecked == R.id.rbAudioNone) {
            settings.setAudioMode(WatermarkSettings.AUDIO_NONE);
        } else {
            settings.setAudioMode(WatermarkSettings.AUDIO_INTERNAL);
        }

        if (binding.rgQuality.getCheckedRadioButtonId() == R.id.rbQuality720) {
            settings.setVideoQuality(WatermarkSettings.QUALITY_720P);
        } else {
            settings.setVideoQuality(WatermarkSettings.QUALITY_1080P);
        }

        settings.setCreatorTransformEnabled(binding.switchCreatorTransform.isChecked());
        settings.setMirrorVideoEnabled(binding.switchMirrorVideo.isChecked());
    }
}
