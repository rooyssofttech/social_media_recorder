package com.socialmedia.recorder.fragments;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.textfield.TextInputEditText;
import com.socialmedia.recorder.R;
import com.socialmedia.recorder.models.PlatformAccount;
import com.socialmedia.recorder.models.StreamingPlatform;
import com.socialmedia.recorder.platforms.FacebookLiveManager;
import com.socialmedia.recorder.platforms.InstagramLiveManager;
import com.socialmedia.recorder.viewmodels.PlatformViewModel;

/**
 * Platform Selection & Account Connection UI (Facebook Live, Instagram Live, Custom RTMP).
 */
public class PlatformFragment extends Fragment {
    private PlatformViewModel viewModel;

    private RadioGroup rgPlatform;
    private RadioButton rbFacebook;
    private RadioButton rbInstagram;
    private RadioButton rbCustom;

    private TextView tvAccountStatus;
    private TextView tvEligibilityNote;
    private TextView tvFeedback;
    private LinearLayout oauthSection;

    private TextInputEditText etMetaAppId;
    private TextInputEditText etLabel;
    private TextInputEditText etRtmpUrl;
    private TextInputEditText etStreamKey;

    private boolean bindingSelection = false;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_platform, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        viewModel = new ViewModelProvider(requireActivity()).get(PlatformViewModel.class);

        rgPlatform = view.findViewById(R.id.rg_platform_select);
        rbFacebook = view.findViewById(R.id.rb_facebook_live);
        rbInstagram = view.findViewById(R.id.rb_instagram_live);
        rbCustom = view.findViewById(R.id.rb_custom_rtmp);

        tvAccountStatus = view.findViewById(R.id.tv_plat_account_status);
        tvEligibilityNote = view.findViewById(R.id.tv_plat_eligibility_note);
        tvFeedback = view.findViewById(R.id.tv_plat_feedback);
        oauthSection = view.findViewById(R.id.container_oauth_section);

        etMetaAppId = view.findViewById(R.id.et_meta_app_id);
        etLabel = view.findViewById(R.id.et_plat_label);
        etRtmpUrl = view.findViewById(R.id.et_plat_rtmp_url);
        etStreamKey = view.findViewById(R.id.et_plat_stream_key);

        rgPlatform.setOnCheckedChangeListener((group, checkedId) -> {
            if (bindingSelection) return;
            StreamingPlatform selected;
            if (checkedId == R.id.rb_instagram_live) {
                selected = StreamingPlatform.INSTAGRAM_LIVE;
            } else if (checkedId == R.id.rb_custom_rtmp) {
                selected = StreamingPlatform.CUSTOM_RTMP;
            } else {
                selected = StreamingPlatform.FACEBOOK_LIVE;
            }
            viewModel.selectPlatform(selected);
        });

        view.findViewById(R.id.btn_plat_oauth_connect).setOnClickListener(v -> {
            StreamingPlatform selected = getCheckedPlatform();
            String appId = textOf(etMetaAppId);
            if (selected == StreamingPlatform.FACEBOOK_LIVE) {
                viewModel.saveFacebookAppId(appId);
            } else if (selected == StreamingPlatform.INSTAGRAM_LIVE) {
                viewModel.saveInstagramAppId(appId);
            }
            viewModel.launchOAuth(requireContext(), selected);
        });

        view.findViewById(R.id.btn_plat_save_rtmp).setOnClickListener(v -> {
            StreamingPlatform selected = getCheckedPlatform();
            viewModel.saveIngestCredentials(
                    selected,
                    textOf(etLabel),
                    textOf(etRtmpUrl),
                    textOf(etStreamKey));
            etStreamKey.setText("");
        });

        view.findViewById(R.id.btn_plat_disconnect).setOnClickListener(v ->
                viewModel.disconnectSelectedPlatform());

        viewModel.getSettings().observe(getViewLifecycleOwner(), settings -> {
            bindingSelection = true;
            StreamingPlatform p = settings.getSelectedPlatform();
            if (p == StreamingPlatform.FACEBOOK_LIVE) {
                rbFacebook.setChecked(true);
                oauthSection.setVisibility(View.VISIBLE);
                etMetaAppId.setText(settings.getFacebookAppId());
            } else if (p == StreamingPlatform.INSTAGRAM_LIVE) {
                rbInstagram.setChecked(true);
                oauthSection.setVisibility(View.VISIBLE);
                etMetaAppId.setText(settings.getInstagramAppId());
            } else {
                rbCustom.setChecked(true);
                oauthSection.setVisibility(View.GONE);
            }
            bindingSelection = false;
        });

        viewModel.getActiveAccount().observe(getViewLifecycleOwner(), this::renderAccount);
        viewModel.getFeedbackMessage().observe(getViewLifecycleOwner(), msg -> {
            if (msg != null && !msg.isEmpty()) {
                tvFeedback.setText(msg);
                Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void renderAccount(@NonNull PlatformAccount account) {
        if (account.isConnected()) {
            tvAccountStatus.setText("Connected: " + account.getDisplayName() + " • " + account.getAccountType());
        } else {
            tvAccountStatus.setText("Status: Not connected to " + account.getPlatform().getDisplayName());
        }

        if (!account.getEligibilityNote().isEmpty()) {
            tvEligibilityNote.setText(account.getEligibilityNote());
        } else if (account.getPlatform() == StreamingPlatform.INSTAGRAM_LIVE) {
            tvEligibilityNote.setText("Instagram Live requires an Instagram Professional (Creator/Business) account and official Live Producer or Meta Graph API access.");
        } else if (account.getPlatform() == StreamingPlatform.FACEBOOK_LIVE) {
            tvEligibilityNote.setText("Requires official Meta OAuth with publish_video approval or a Facebook Live Producer RTMPS Stream Key.");
        } else {
            tvEligibilityNote.setText("Supports any standard RTMP or RTMPS server URL and stream key.");
        }

        String defaultUrl = "";
        if (account.getPlatform() == StreamingPlatform.FACEBOOK_LIVE) {
            defaultUrl = FacebookLiveManager.DEFAULT_RTMPS_URL;
        } else if (account.getPlatform() == StreamingPlatform.INSTAGRAM_LIVE) {
            defaultUrl = InstagramLiveManager.DEFAULT_RTMPS_URL;
        }
        etRtmpUrl.setText(account.getRtmpIngestUrl().isEmpty() ? defaultUrl : account.getRtmpIngestUrl());
        if (!account.getDisplayName().equals("Not connected")) {
            etLabel.setText(account.getDisplayName());
        } else {
            etLabel.setText("");
        }
    }

    @NonNull
    private StreamingPlatform getCheckedPlatform() {
        int id = rgPlatform.getCheckedRadioButtonId();
        if (id == R.id.rb_instagram_live) return StreamingPlatform.INSTAGRAM_LIVE;
        if (id == R.id.rb_custom_rtmp) return StreamingPlatform.CUSTOM_RTMP;
        return StreamingPlatform.FACEBOOK_LIVE;
    }

    @NonNull
    private String textOf(@Nullable TextInputEditText field) {
        if (field == null || field.getText() == null) return "";
        return field.getText().toString().trim();
    }
}
