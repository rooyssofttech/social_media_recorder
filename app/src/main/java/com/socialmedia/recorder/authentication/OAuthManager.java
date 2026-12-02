package com.socialmedia.recorder.authentication;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Base64;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.socialmedia.recorder.models.StreamingPlatform;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.UUID;

/**
 * Official OAuth 2.0 + PKCE workflow coordinator using external system browser redirect URI.
 * Never embeds WebView password forms or unofficial authentication endpoints.
 */
public class OAuthManager {
    public static final String REDIRECT_URI = "socialmediarecorder://oauth/callback";
    private static final String PREF_OAUTH_STATE = "smr_oauth_pending";
    private static final String KEY_STATE = "pending_state";
    private static final String KEY_VERIFIER = "pending_verifier";
    private static final String KEY_PLATFORM = "pending_platform";

    private final Context appContext;
    private final SecureCredentialManager credentialManager;
    private final SharedPreferences oauthStatePrefs;

    public interface OAuthCallbackListener {
        void onOAuthSuccess(@NonNull StreamingPlatform platform, @Nullable String codeOrToken);
        void onOAuthError(@NonNull String message);
    }

    public OAuthManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.credentialManager = new SecureCredentialManager(appContext);
        this.oauthStatePrefs = appContext.getSharedPreferences(PREF_OAUTH_STATE, Context.MODE_PRIVATE);
    }

    /**
     * Opens official Facebook OAuth dialog in the user's browser.
     * Requires a registered Meta App ID configured by the developer/organization.
     */
    public boolean launchFacebookOAuth(@NonNull Context activityContext, @NonNull String facebookAppId) {
        String cleanId = facebookAppId.trim();
        if (cleanId.isEmpty()) {
            return false;
        }
        String state = generateRandomState(StreamingPlatform.FACEBOOK_LIVE);
        String codeVerifier = generateCodeVerifier();
        savePendingRequest(StreamingPlatform.FACEBOOK_LIVE, state, codeVerifier);

        Uri authUri = Uri.parse("https://www.facebook.com/v19.0/dialog/oauth")
                .buildUpon()
                .appendQueryParameter("client_id", cleanId)
                .appendQueryParameter("redirect_uri", REDIRECT_URI)
                .appendQueryParameter("state", state)
                .appendQueryParameter("response_type", "token")
                .appendQueryParameter("scope", "pages_show_list,pages_read_engagement,publish_video")
                .build();

        return launchExternalBrowser(activityContext, authUri);
    }

    /**
     * Opens official Meta / Instagram OAuth dialog for Instagram Live Producer API permissions.
     */
    public boolean launchInstagramOAuth(@NonNull Context activityContext, @NonNull String instagramAppId) {
        String cleanId = instagramAppId.trim();
        if (cleanId.isEmpty()) {
            return false;
        }
        String state = generateRandomState(StreamingPlatform.INSTAGRAM_LIVE);
        String codeVerifier = generateCodeVerifier();
        String challenge = createS256Challenge(codeVerifier);
        savePendingRequest(StreamingPlatform.INSTAGRAM_LIVE, state, codeVerifier);

        Uri authUri = Uri.parse("https://www.facebook.com/v19.0/dialog/oauth")
                .buildUpon()
                .appendQueryParameter("client_id", cleanId)
                .appendQueryParameter("redirect_uri", REDIRECT_URI)
                .appendQueryParameter("state", state)
                .appendQueryParameter("response_type", "token")
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("scope", "instagram_basic,instagram_manage_comments,pages_show_list")
                .build();

        return launchExternalBrowser(activityContext, authUri);
    }

    public void handleRedirectIntent(@Nullable Intent intent, @NonNull OAuthCallbackListener listener) {
        if (intent == null || intent.getData() == null) {
            return;
        }
        Uri data = intent.getData();
        if (!"socialmediarecorder".equals(data.getScheme()) || !"oauth".equals(data.getHost())) {
            return;
        }

        // Parse both query parameters and URL fragment parameters (Meta response_type=token uses fragment)
        Uri parseTarget = data;
        if (data.getFragment() != null && !data.getFragment().isEmpty()) {
            parseTarget = Uri.parse("socialmediarecorder://oauth/callback?" + data.getFragment());
        }

        String error = parseTarget.getQueryParameter("error");
        if (error != null) {
            String desc = parseTarget.getQueryParameter("error_description");
            clearPendingRequest();
            listener.onOAuthError(desc != null ? desc : ("OAuth failed: " + error));
            return;
        }

        String expectedState = oauthStatePrefs.getString(KEY_STATE, "");
        String returnedState = parseTarget.getQueryParameter("state");
        String platformId = oauthStatePrefs.getString(KEY_PLATFORM, StreamingPlatform.FACEBOOK_LIVE.getId());
        StreamingPlatform platform = StreamingPlatform.fromId(platformId);

        if (expectedState.isEmpty() || returnedState == null || !expectedState.equals(returnedState)) {
            clearPendingRequest();
            listener.onOAuthError("OAuth state verification failed. Please retry account connection.");
            return;
        }

        String accessToken = parseTarget.getQueryParameter("access_token");
        String code = parseTarget.getQueryParameter("code");
        clearPendingRequest();

        if (accessToken != null && !accessToken.isEmpty()) {
            credentialManager.saveAccessToken(platform, accessToken);
            listener.onOAuthSuccess(platform, accessToken);
        } else if (code != null && !code.isEmpty()) {
            listener.onOAuthSuccess(platform, code);
        } else {
            listener.onOAuthError("OAuth callback did not contain an access token or authorization code.");
        }
    }

    public void disconnectPlatform(@NonNull StreamingPlatform platform) {
        credentialManager.clearPlatformCredentials(platform);
    }

    private boolean launchExternalBrowser(@NonNull Context activityContext, @NonNull Uri authUri) {
        Intent viewIntent = new Intent(Intent.ACTION_VIEW, authUri);
        viewIntent.addCategory(Intent.CATEGORY_BROWSABLE);
        if (!(activityContext instanceof android.app.Activity)) {
            viewIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        try {
            activityContext.startActivity(viewIntent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void savePendingRequest(@NonNull StreamingPlatform platform, @NonNull String state, @NonNull String verifier) {
        oauthStatePrefs.edit()
                .putString(KEY_PLATFORM, platform.getId())
                .putString(KEY_STATE, state)
                .putString(KEY_VERIFIER, verifier)
                .apply();
    }

    private void clearPendingRequest() {
        oauthStatePrefs.edit().clear().apply();
    }

    private String generateRandomState(@NonNull StreamingPlatform platform) {
        return platform.getId() + "_" + UUID.randomUUID().toString().replace("-", "");
    }

    private String generateCodeVerifier() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.encodeToString(bytes, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    private String createS256Challenge(@NonNull String verifier) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.encodeToString(digest, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        } catch (Exception e) {
            return verifier;
        }
    }
}
