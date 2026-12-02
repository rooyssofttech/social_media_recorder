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

import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Official Facebook Live integration manager.
 * Supports:
 * 1) Official Meta OAuth 2.0 browser flow + Graph API v19.0 /live_videos creation (when Meta App ID & publish_video approved)
 * 2) Official Facebook Live Producer RTMPS ingest URL + encrypted Stream Key
 * Never collects passwords or uses private APIs.
 */
public class FacebookLiveManager {
    public static final String DEFAULT_RTMPS_URL = "rtmps://live-api-s.facebook.com:443/rtmp/";

    public interface Callback {
        void onSuccess(@NonNull PlatformAccount account);
        void onError(@NonNull String message);
    }

    private final Context appContext;
    private final SettingsRepository settingsRepository;
    private final SecureCredentialManager credentialManager;
    private final OAuthManager oAuthManager;
    private final OkHttpClient httpClient = new OkHttpClient();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    public FacebookLiveManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.settingsRepository = SettingsRepository.getInstance(appContext);
        this.credentialManager = new SecureCredentialManager(appContext);
        this.oAuthManager = new OAuthManager(appContext);
    }

    @NonNull
    public PlatformAccount getAccount() {
        PlatformAccount account = settingsRepository.getPlatformAccount(StreamingPlatform.FACEBOOK_LIVE);
        boolean hasToken = credentialManager.getAccessToken(StreamingPlatform.FACEBOOK_LIVE) != null;
        boolean hasKey = credentialManager.hasStreamKey(StreamingPlatform.FACEBOOK_LIVE);
        account.setConnected(hasToken || hasKey);
        if (hasKey && !hasToken) {
            account.setLiveEligible(true);
            if (account.getRtmpIngestUrl().isEmpty()) {
                account.setRtmpIngestUrl(DEFAULT_RTMPS_URL);
            }
        }
        return account;
    }

    public boolean startOfficialOAuth(@NonNull Context activityContext, @NonNull String facebookAppId) {
        return oAuthManager.launchFacebookOAuth(activityContext, facebookAppId);
    }

    public void verifyConnectedAccount(@NonNull Callback callback) {
        String token = credentialManager.getAccessToken(StreamingPlatform.FACEBOOK_LIVE);
        if (token == null || token.isEmpty()) {
            callback.onError("No Facebook OAuth token found. Connect via OAuth or configure Facebook Live Producer RTMPS credentials.");
            return;
        }
        executor.execute(() -> {
            Request request = new Request.Builder()
                    .url("https://graph.facebook.com/v19.0/me?fields=id,name,accounts{id,name,access_token}&access_token=" + token)
                    .get()
                    .build();
            try (Response response = httpClient.newCall(request).execute()) {
                String body = response.body() != null ? response.body().string() : "";
                if (!response.isSuccessful()) {
                    callback.onError("Facebook Graph API check failed (HTTP " + response.code()
                            + "). Ensure Meta App ID is valid and publish_video permission is approved.");
                    return;
                }
                JSONObject json = new JSONObject(body);
                String name = json.optString("name", "Facebook User");
                String id = json.optString("id", "");
                String pageInfo = "Profile";
                JSONObject accountsObj = json.optJSONObject("accounts");
                if (accountsObj != null) {
                    JSONArray data = accountsObj.optJSONArray("data");
                    if (data != null && data.length() > 0) {
                        JSONObject firstPage = data.getJSONObject(0);
                        name = firstPage.optString("name", name) + " (Page)";
                        id = firstPage.optString("id", id);
                        pageInfo = "Facebook Page (Live API Eligible)";
                    }
                }
                PlatformAccount account = new PlatformAccount(StreamingPlatform.FACEBOOK_LIVE);
                account.setAccountId(id);
                account.setDisplayName(name);
                account.setAccountType(pageInfo);
                account.setConnected(true);
                account.setLiveEligible(true);
                account.setEligibilityNote("Authenticated via Meta Graph API v19.0");
                account.setRtmpIngestUrl(DEFAULT_RTMPS_URL);
                settingsRepository.savePlatformAccount(account);
                callback.onSuccess(account);
            } catch (Exception e) {
                callback.onError("Unable to verify Facebook account: " + e.getMessage());
            }
        });
    }

    /**
     * Provisions an official Facebook Live broadcast endpoint via Graph API /live_videos when OAuth token is active.
     */
    public void provisionLiveBroadcast(@NonNull String title, @NonNull Callback callback) {
        String token = credentialManager.getAccessToken(StreamingPlatform.FACEBOOK_LIVE);
        if (token == null || token.isEmpty()) {
            // Fall back to official Live Producer manual stream key if saved
            if (credentialManager.hasStreamKey(StreamingPlatform.FACEBOOK_LIVE)) {
                callback.onSuccess(getAccount());
            } else {
                callback.onError("Facebook account is not connected or Live Producer stream key is missing.");
            }
            return;
        }
        executor.execute(() -> {
            PlatformAccount acct = getAccount();
            String targetNode = !acct.getAccountId().isEmpty() ? acct.getAccountId() : "me";
            RequestBody form = new FormBody.Builder()
                    .add("status", "LIVE_NOW")
                    .add("title", title)
                    .add("description", "Streamed live with Social Media Recorder")
                    .add("access_token", token)
                    .build();
            Request req = new Request.Builder()
                    .url("https://graph.facebook.com/v19.0/" + targetNode + "/live_videos")
                    .post(form)
                    .build();
            try (Response resp = httpClient.newCall(req).execute()) {
                String body = resp.body() != null ? resp.body().string() : "";
                if (!resp.isSuccessful()) {
                    callback.onError("Facebook Live creation denied (HTTP " + resp.code()
                            + "). App Review approval for publish_video may be required, or enter your Facebook Live Producer Stream Key.");
                    return;
                }
                JSONObject json = new JSONObject(body);
                String secureUrl = json.optString("secure_stream_url", "");
                if (secureUrl.isEmpty()) {
                    callback.onError("Facebook Graph API did not return a secure_stream_url.");
                    return;
                }
                splitAndSaveIngestUrl(acct, secureUrl);
                callback.onSuccess(acct);
            } catch (Exception e) {
                callback.onError("Facebook Live provisioning failed: " + e.getMessage());
            }
        });
    }

    public void saveLiveProducerCredentials(@NonNull String displayName, @Nullable String rtmpUrl, @NonNull String streamKey) {
        String finalUrl = (rtmpUrl == null || rtmpUrl.trim().isEmpty()) ? DEFAULT_RTMPS_URL : rtmpUrl.trim();
        credentialManager.saveStreamKey(StreamingPlatform.FACEBOOK_LIVE, streamKey.trim());
        PlatformAccount acct = getAccount();
        acct.setDisplayName(displayName.trim().isEmpty() ? "Facebook Live Producer" : displayName.trim());
        acct.setAccountType("Official Live Producer RTMPS");
        acct.setConnected(true);
        acct.setLiveEligible(true);
        acct.setEligibilityNote("Official Facebook Live Producer RTMPS ingest configured.");
        acct.setRtmpIngestUrl(finalUrl);
        settingsRepository.savePlatformAccount(acct);
    }

    @Nullable
    public String getDecryptedStreamKey() {
        return credentialManager.getStreamKey(StreamingPlatform.FACEBOOK_LIVE);
    }

    public void disconnect() {
        oAuthManager.disconnectPlatform(StreamingPlatform.FACEBOOK_LIVE);
        settingsRepository.clearPlatformAccount(StreamingPlatform.FACEBOOK_LIVE);
    }

    private void splitAndSaveIngestUrl(@NonNull PlatformAccount acct, @NonNull String fullUrl) {
        int lastSlash = fullUrl.lastIndexOf('/');
        if (lastSlash > 8 && lastSlash < fullUrl.length() - 1) {
            String baseUrl = fullUrl.substring(0, lastSlash + 1);
            String streamKey = fullUrl.substring(lastSlash + 1);
            acct.setRtmpIngestUrl(baseUrl);
            credentialManager.saveStreamKey(StreamingPlatform.FACEBOOK_LIVE, streamKey);
        } else {
            acct.setRtmpIngestUrl(DEFAULT_RTMPS_URL);
        }
        acct.setLiveEligible(true);
        acct.setConnected(true);
        settingsRepository.savePlatformAccount(acct);
    }
}
