package com.socialmedia.recorder.activities;

import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.appbar.MaterialToolbar;
import com.socialmedia.recorder.R;
import com.socialmedia.recorder.fragments.PlatformFragment;
import com.socialmedia.recorder.viewmodels.PlatformViewModel;

/**
 * Standalone Activity for Platform Selection & Official OAuth Redirect Callback handling.
 */
public class PlatformSelectionActivity extends AppCompatActivity {
    private PlatformViewModel viewModel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_platform_selection);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material);
        toolbar.setNavigationOnClickListener(v -> finish());

        viewModel = new ViewModelProvider(this).get(PlatformViewModel.class);

        if (savedInstanceState == null) {
            getSupportFragmentManager().beginTransaction()
                    .replace(R.id.platform_fragment_container, new PlatformFragment())
                    .commit();
        }

        viewModel.handleOAuthRedirect(getIntent());
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (viewModel != null) {
            viewModel.handleOAuthRedirect(intent);
        }
    }
}
