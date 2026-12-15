package com.example.screenrecorder;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.screenrecorder.databinding.ActivitySocialAccountsBinding;
import com.example.screenrecorder.social.SocialAccount;
import com.example.screenrecorder.social.SocialAccountManager;
import com.example.screenrecorder.social.SocialPlatform;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.List;

/**
 * Connects Facebook, YouTube, and Twitter/X using installed apps and Android's
 * system AccountManager (zero manual credential entry), supports multiple accounts,
 * and lets the user choose the default Live account.
 */
public class SocialAccountsActivity extends AppCompatActivity {

    private ActivitySocialAccountsBinding binding;
    private SocialAccountManager accountManager;
    private SocialAccountsAdapter adapter;
    private SocialPlatform pendingPlatform;

    private final ActivityResultLauncher<Intent> accountPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null
                        && pendingPlatform != null) {
                    String accountName = result.getData().getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
                    if (accountName != null && !accountName.trim().isEmpty()) {
                        saveInstalledAppAccount(pendingPlatform, accountName.trim(), false);
                    }
                }
                pendingPlatform = null;
            });

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivitySocialAccountsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        accountManager = new SocialAccountManager(this);

        binding.toolbarSocial.setNavigationOnClickListener(v -> finish());

        adapter = new SocialAccountsAdapter(new SocialAccountsAdapter.AccountActionListener() {
            @Override
            public void onSetDefault(SocialAccount account) {
                accountManager.setDefaultAccount(account.id);
                Toast.makeText(SocialAccountsActivity.this,
                        getString(R.string.default_account_updated, account.accountName),
                        Toast.LENGTH_SHORT).show();
                refreshList();
            }

            @Override
            public void onEdit(SocialAccount account) {
                // No manual credentials to edit when using installed app
            }

            @Override
            public void onDelete(SocialAccount account) {
                new MaterialAlertDialogBuilder(SocialAccountsActivity.this)
                        .setTitle(R.string.remove_account_title)
                        .setMessage(getString(R.string.remove_account_msg, account.accountName))
                        .setPositiveButton(R.string.remove, (d, w) -> {
                            accountManager.removeAccount(account.id);
                            refreshList();
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
            }
        });

        binding.rvSocialAccounts.setLayoutManager(new LinearLayoutManager(this));
        binding.rvSocialAccounts.setAdapter(adapter);

        binding.btnConnectFacebook.setOnClickListener(v -> connectWithInstalledApp(SocialPlatform.FACEBOOK));
        binding.btnConnectYouTube.setOnClickListener(v -> connectWithInstalledApp(SocialPlatform.YOUTUBE));
        binding.btnConnectTwitter.setOnClickListener(v -> connectWithInstalledApp(SocialPlatform.TWITTER_X));

        refreshList();
    }

    private void refreshList() {
        List<SocialAccount> accounts = accountManager.getAccounts();
        adapter.submitList(accounts);
        binding.tvEmptyAccounts.setVisibility(accounts.isEmpty() ? View.VISIBLE : View.GONE);

        SocialAccount def = accountManager.getDefaultAccount();
        if (def != null) {
            binding.tvDefaultAccountSummary.setText(def.platform.displayName + " • " + def.accountName);
        } else {
            binding.tvDefaultAccountSummary.setText(R.string.no_default_account);
        }

        updatePlatformButtonLabels();
    }

    private void updatePlatformButtonLabels() {
        binding.btnConnectFacebook.setText(SocialPlatform.FACEBOOK.isAppInstalled(this)
                ? "Facebook ✓" : "Facebook");
        binding.btnConnectYouTube.setText(SocialPlatform.YOUTUBE.isAppInstalled(this)
                ? "YouTube ✓" : "YouTube");
        binding.btnConnectTwitter.setText(SocialPlatform.TWITTER_X.isAppInstalled(this)
                ? "Twitter / X ✓" : "Twitter / X");
    }

    private void connectWithInstalledApp(SocialPlatform platform) {
        // 1. Check if system AccountManager has accounts for this platform (e.g., Google/YouTube)
        AccountManager am = AccountManager.get(this);
        Account[] existingSysAccounts = am.getAccountsByType(platform.systemAccountType);
        if (existingSysAccounts.length > 0 || platform == SocialPlatform.YOUTUBE) {
            try {
                pendingPlatform = platform;
                Intent chooseIntent = AccountManager.newChooseAccountIntent(
                        null,
                        null,
                        new String[]{platform.systemAccountType},
                        "Select " + platform.displayName + " account",
                        null,
                        null,
                        null
                );
                accountPickerLauncher.launch(chooseIntent);
                return;
            } catch (Exception ignored) {
                pendingPlatform = null;
            }
        }

        // 2. Connect directly via the installed social app (zero credentials needed)
        if (platform.isAppInstalled(this)) {
            int countForPlatform = 1;
            for (SocialAccount acc : accountManager.getAccounts()) {
                if (acc.platform == platform) {
                    countForPlatform++;
                }
            }
            String label = countForPlatform == 1
                    ? platform.displayName + " (Installed App)"
                    : platform.displayName + " Account #" + countForPlatform;
            saveInstalledAppAccount(platform, label, true);
        } else {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(platform.displayName + " Not Installed")
                    .setMessage(platform.displayName
                            + " app is not installed on this device. Install it or open it in browser to use Live.")
                    .setPositiveButton("Open in Browser", (d, w) -> {
                        Intent intent = platform.buildLaunchLiveIntent(this);
                        if (intent != null) {
                            startActivity(intent);
                        }
                        saveInstalledAppAccount(platform, platform.displayName + " (Web)", false);
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        }
    }

    private void saveInstalledAppAccount(SocialPlatform platform, String accountName, boolean launchApp) {
        boolean isFirst = accountManager.getAccountCount() == 0;
        SocialAccount account = new SocialAccount(
                platform,
                accountName,
                platform.defaultRtmpUrl,
                "",
                true,
                isFirst
        );
        accountManager.addOrUpdateAccount(account);
        refreshList();
        Toast.makeText(this,
                getString(R.string.account_connected_toast, platform.displayName, accountName),
                Toast.LENGTH_SHORT).show();

        if (launchApp) {
            Intent intent = platform.buildLaunchLiveIntent(this);
            if (intent != null) {
                try {
                    startActivity(intent);
                } catch (Exception ignored) {
                }
            }
        }
    }
}
