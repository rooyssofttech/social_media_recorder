package com.socialmedia.recorder.fragments;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.textfield.TextInputEditText;
import com.socialmedia.recorder.R;
import com.socialmedia.recorder.models.UserSettings;
import com.socialmedia.recorder.utils.DeviceCapabilityHelper;
import com.socialmedia.recorder.viewmodels.SettingsViewModel;

/**
 * Streaming Configuration & Encoder Settings UI.
 */
public class SettingsFragment extends Fragment {
    private SettingsViewModel viewModel;

    private TextInputEditText etStreamTitle;
    private RadioButton rb720p;
    private RadioButton rb1080p;
    private RadioButton rbFps24;
    private RadioButton rbFps30;
    private RadioButton rbFps60;
    private RadioButton rbVbr1500;
    private RadioButton rbVbr2500;
    private RadioButton rbVbr4500;
    private RadioButton rbAbr96;
    private RadioButton rbAbr128;
    private RadioButton rbAbr192;
    private SwitchMaterial swInternalAudio;
    private SwitchMaterial swAutoReconnect;
    private SwitchMaterial swOverlayAuto;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        viewModel = new ViewModelProvider(requireActivity()).get(SettingsViewModel.class);

        TextView tvCaps = view.findViewById(R.id.tv_settings_device_caps);
        tvCaps.setText("Device H.264 Capabilities: " + DeviceCapabilityHelper.getMaxSupportedResolutionSummary());

        etStreamTitle = view.findViewById(R.id.et_set_stream_title);
        rb720p = view.findViewById(R.id.rb_res_720p);
        rb1080p = view.findViewById(R.id.rb_res_1080p);
        rbFps24 = view.findViewById(R.id.rb_fps_24);
        rbFps30 = view.findViewById(R.id.rb_fps_30);
        rbFps60 = view.findViewById(R.id.rb_fps_60);
        rbVbr1500 = view.findViewById(R.id.rb_vbr_1500);
        rbVbr2500 = view.findViewById(R.id.rb_vbr_2500);
        rbVbr4500 = view.findViewById(R.id.rb_vbr_4500);
        rbAbr96 = view.findViewById(R.id.rb_abr_96);
        rbAbr128 = view.findViewById(R.id.rb_abr_128);
        rbAbr192 = view.findViewById(R.id.rb_abr_192);
        swInternalAudio = view.findViewById(R.id.sw_internal_audio);
        swAutoReconnect = view.findViewById(R.id.sw_auto_reconnect);
        swOverlayAuto = view.findViewById(R.id.sw_overlay_auto);

        if (!DeviceCapabilityHelper.is1080pAvcSupported()) {
            rb1080p.setEnabled(false);
            rb1080p.setText("1080p FHD (Unsupported)");
        }

        view.findViewById(R.id.btn_save_settings).setOnClickListener(v -> saveForm());

        viewModel.getSettings().observe(getViewLifecycleOwner(), this::bindSettings);
    }

    private void bindSettings(@NonNull UserSettings s) {
        etStreamTitle.setText(s.getStreamTitle());
        if (s.getVideoHeight() >= 1080 || s.getVideoWidth() >= 1920) {
            rb1080p.setChecked(true);
        } else {
            rb720p.setChecked(true);
        }

        if (s.getFps() == 24) rbFps24.setChecked(true);
        else if (s.getFps() == 60) rbFps60.setChecked(true);
        else rbFps30.setChecked(true);

        if (s.getVideoBitrateBps() <= 1_800_000) rbVbr1500.setChecked(true);
        else if (s.getVideoBitrateBps() >= 4_000_000) rbVbr4500.setChecked(true);
        else rbVbr2500.setChecked(true);

        if (s.getAudioBitrateBps() <= 96_000) rbAbr96.setChecked(true);
        else if (s.getAudioBitrateBps() >= 192_000) rbAbr192.setChecked(true);
        else rbAbr128.setChecked(true);

        swInternalAudio.setChecked(s.isCaptureInternalAudio());
        swAutoReconnect.setChecked(s.isAutoReconnect());
        swOverlayAuto.setChecked(s.isOverlayAutoLaunch());
    }

    private void saveForm() {
        UserSettings s = viewModel.getCurrentSettings();
        String title = etStreamTitle.getText() != null ? etStreamTitle.getText().toString().trim() : "";
        s.setStreamTitle(title.isEmpty() ? "Live Screen Broadcast" : title);

        if (rb1080p.isChecked()) {
            s.setVideoWidth(1920);
            s.setVideoHeight(1080);
        } else {
            s.setVideoWidth(1280);
            s.setVideoHeight(720);
        }

        if (rbFps24.isChecked()) s.setFps(24);
        else if (rbFps60.isChecked()) s.setFps(60);
        else s.setFps(30);

        if (rbVbr1500.isChecked()) s.setVideoBitrateBps(1_500_000);
        else if (rbVbr4500.isChecked()) s.setVideoBitrateBps(4_500_000);
        else s.setVideoBitrateBps(2_500_000);

        if (rbAbr96.isChecked()) s.setAudioBitrateBps(96_000);
        else if (rbAbr192.isChecked()) s.setAudioBitrateBps(192_000);
        else s.setAudioBitrateBps(128_000);

        s.setCaptureInternalAudio(swInternalAudio.isChecked());
        s.setAutoReconnect(swAutoReconnect.isChecked());
        s.setOverlayAutoLaunch(swOverlayAuto.isChecked());

        viewModel.saveSettings(s);
        Toast.makeText(requireContext(), "Streaming settings saved.", Toast.LENGTH_SHORT).show();
    }
}
