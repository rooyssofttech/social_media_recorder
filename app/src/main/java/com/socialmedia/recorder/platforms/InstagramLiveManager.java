package com.socialmedia.recorder.platforms;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.socialmedia.recorder.authentication.OAuthManager;
import com.socialmedia.recorder.authentication.SecureCredentialManager;
import com.socialmedia.recorder.models.PlatformAccount;
import com.socialmedia.recorder.models.StreamingPlatform;
import com.socialmedia.recorder.repositories.SettingsRepository;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Official Instagram Live integration manager.
 * Honors Meta / Instagram API restrictions:
 * - Official OAuth verification for connected Facebook Page -> linked Instagram Professional (Creator/Business) Account
 * - Official Instagram Live Producer RTMPS ingest URL + encrypted Stream Key
 * - Personal Instagram accounts and unofficial private APIs are NOT supported and clearly reported.
 */
public class InstagramLiveManager {
    public static final String DEFAULT_RTMPS_URL = "rtmps://live-upload.instagram.com:443/rtmp/";

    public interface Callback {
        void onSuccess(@NonNull PlatformAccount account);
        void onError(@NonNull String message);
    }

    private final SettingsRepository settingsRepository;
    private final SecureCredentialManager credentialManager;
    private final OAuthManager oAuthManager;
    private final OkHttpClient httpClient = new OkHttpClient();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    public InstagramLiveManager(@NonNull Context context) {
        Context appContext = context.getApplicationContext();
        this.settingsRepository = SettingsRepository.getInstance(appContext);
        this.credentialManager = new SecureCredentialManager(appContext);
        this.oAuthManager = new OAuthManager(appContext);
    }

    @NonNull
    public PlatformAccount getAccount() {
        PlatformAccount account = settingsRepository.getPlatformAccount(StreamingPlatform.INSTAGRAM_LIVE);
        boolean hasToken = credentialManager.getAccessToken(StreamingPlatform.INSTAGRAM_LIVE) != null;
        boolean hasKey = credentialManager.hasStreamKey(StreamingPlatform.INSTAGRAM_LIVE);
        account.setConnected(hasToken || hasKey);
        if (hasKey && !hasToken) {
            account.setLiveEligible(true);
            if (account.getRtmpIngestUrl().isEmpty()) {
                account.setRtmpIngestUrl(DEFAULT_RTMPS_URL);
            }
        }
        return account;
    }

    public boolean startOfficialOAuth(@NonNull Context activityContext, @NonNull String instagramAppId) {
        return oAuthManager.launchInstagramOAuth(activityContext, instagramAppId);
    }

    /**
     * Checks via Meta Graph API whether the authenticated user has a linked Instagram Professional Account
     * (required by Meta for third-party Instagram integrations & Live Producer access).
     */
    public void verifyProfessionalAccount(@NonNull Callback callback) {
        String token = credentialManager.getAccessToken(StreamingPlatform.INSTAGRAM_LIVE);
        if (token == null || token.isEmpty()) {
            callback.onError("No Instagram/Meta OAuth token present. Authenticate via OAuth or enter your Instagram Live Producer Stream Key.");
            return;
        }
        executor.execute(() -> {
            Request req = new Request.Builder()
                    .url("https://graph.facebook.com/v19.0/me/accounts?fields=name,instagram_business_account{id,username}&access_token=" + token)
                    .get()
                    .build();
            try (Response resp = httpClient.newCall(req).execute()) {
                String body = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    callback.onError("Instagram Graph API check failed (HTTP " + resp.code() + ").");
                    return;
                }
                JSONObject root = new JSONObject(body);
                JSONArray pages = root.optJSONArray("data");
                if (pages != null) {
                    for (int i = 0; i < pages.length(); i++) {
                        JSONObject page = pages.getJSONObject(i);
                        JSONObject ig = page.optJSONObject("instagram_business_account");
                        if (ig != null) {
                            String igId = ig.optString("id", "");
                            String username = ig.optString("username", "Instagram Pro");
                            PlatformAccount acct = new PlatformAccount(StreamingPlatform.INSTAGRAM_LIVE);
                            acct.setAccountId(igId);
                            acct.setDisplayName("@" + username);
                            acct.setAccountType("Instagram Professional (Creator/Business)");
                            acct.setConnected(true);
                            boolean hasKey = credentialManager.hasStreamKey(StreamingPlatform.INSTAGRAM_LIVE);
                            acct.setLiveEligible(hasKey);
                            acct.setEligibilityNote(hasKey
                                    ? "Instagram Professional verified + Live Producer stream key ready."
                                    : "Professional account verified. Enter Instagram Live Producer Stream Key from instagram.com/live/producer to start RTMPS broadcast.");
                            acct.setRtmpIngestUrl(DEFAULT_RTMPS_URL);
                            settingsRepository.savePlatformAccount(acct);
                            callback.onSuccess(acct);
                            return;
                        }
                    }
                }
                PlatformAccount ineligible = new PlatformAccount(StreamingPlatform.INSTAGRAM_LIVE);
                ineligible.setConnected(true);
                ineligible.setLiveEligible(false);
                ineligible.setAccountType("Not Eligible (No Linked Professional Account)");
                ineligible.setDisplayName("Instagram Account");
                ineligible.setEligibilityNote("Meta requires an Instagram Creator or Business account linked to a Facebook Page.");
                settingsRepository.savePlatformAccount(ineligible);
                callback.onError("No linked Instagram Professional (Creator/Business) account found on Meta Pages.");
            } catch (Exception e) {
                callback.onError("Unable to verify Instagram Professional eligibility: " + e.getMessage());
            }
        });
    }

    public void saveLiveProducerCredentials(@NonNull String handleOrName, @Nullable String rtmpUrl, @NonNull String streamKey) {
        String finalUrl = (rtmpUrl == null || rtmpUrl.trim().isEmpty()) ? DEFAULT_RTMPS_URL : rtmpUrl.trim();
        credentialManager.saveStreamKey(StreamingPlatform.INSTAGRAM_LIVE, streamKey.trim());
        PlatformAccount acct = getAccount();
        acct.setDisplayName(handleOrName.trim().isEmpty() ? "Instagram Live Producer" : handleOrName.trim());
        acct.setAccountType("Instagram Professional • Official Live Producer");
        acct.setConnected(true);
        acct.setLiveEligible(true);
        acct.setEligibilityNote("Configured via official Instagram Live Producer RTMPS.");
        acct.setRtmpIngestUrl(finalUrl);
        settingsRepository.savePlatformAccount(acct);
    }

    @Nullable
    public String getDecryptedStreamKey() {
        return credentialManager.getStreamKey(StreamingPlatform.INSTAGRAM_LIVE);
    }

    public void disconnect() {
        oAuthManager.disconnectPlatform(StreamingPlatform.INSTAGRAM_LIVE);
        settingsRepository.clearPlatformAccount(StreamingPlatform.INSTAGRAM_LIVE);
    }
}
