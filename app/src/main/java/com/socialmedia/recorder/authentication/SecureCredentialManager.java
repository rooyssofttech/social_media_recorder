package com.socialmedia.recorder.authentication;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.socialmedia.recorder.models.StreamingPlatform;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Android Keystore-backed AES-256-GCM encryption for OAuth access tokens and stream keys.
 * Sensitive credentials are never stored in plaintext or written to logs.
 */
public class SecureCredentialManager {
    private static final String TAG = "SecureCredManager";
    private static final String KEYSTORE_PROVIDER = "AndroidKeyStore";
    private static final String KEY_ALIAS = "social_media_recorder_cred_key_v1";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final String PREFS_NAME = "smr_encrypted_credentials";
    private static final int GCM_TAG_BITS = 128;

    private final SharedPreferences prefs;

    public SecureCredentialManager(@NonNull Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public void saveAccessToken(@NonNull StreamingPlatform platform, @Nullable String token) {
        saveSecret("oauth_token_" + platform.getId(), token);
    }

    @Nullable
    public String getAccessToken(@NonNull StreamingPlatform platform) {
        return readSecret("oauth_token_" + platform.getId());
    }

    public void saveStreamKey(@NonNull StreamingPlatform platform, @Nullable String streamKey) {
        saveSecret("stream_key_" + platform.getId(), streamKey);
    }

    @Nullable
    public String getStreamKey(@NonNull StreamingPlatform platform) {
        return readSecret("stream_key_" + platform.getId());
    }

    public boolean hasStreamKey(@NonNull StreamingPlatform platform) {
        String key = getStreamKey(platform);
        return key != null && !key.trim().isEmpty();
    }

    public void clearPlatformCredentials(@NonNull StreamingPlatform platform) {
        prefs.edit()
                .remove("oauth_token_" + platform.getId())
                .remove("stream_key_" + platform.getId())
                .apply();
    }

    public void clearAll() {
        prefs.edit().clear().apply();
    }

    private void saveSecret(@NonNull String key, @Nullable String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            prefs.edit().remove(key).apply();
            return;
        }
        try {
            SecretKey secretKey = getOrCreateSecretKey();
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey);
            byte[] iv = cipher.getIV();
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            String encoded = Base64.encodeToString(iv, Base64.NO_WRAP)
                    + ":"
                    + Base64.encodeToString(encrypted, Base64.NO_WRAP);
            prefs.edit().putString(key, encoded).apply();
        } catch (Exception e) {
            Log.e(TAG, "Failed to encrypt credential for key: " + key, e);
        }
    }

    @Nullable
    private String readSecret(@NonNull String key) {
        String encoded = prefs.getString(key, null);
        if (encoded == null || !encoded.contains(":")) {
            return null;
        }
        try {
            String[] parts = encoded.split(":", 2);
            byte[] iv = Base64.decode(parts[0], Base64.NO_WRAP);
            byte[] encrypted = Base64.decode(parts[1], Base64.NO_WRAP);
            SecretKey secretKey = getOrCreateSecretKey();
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] decrypted = cipher.doFinal(encrypted);
            return new String(decrypted, StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.e(TAG, "Failed to decrypt credential for key: " + key, e);
            return null;
        }
    }

    private synchronized SecretKey getOrCreateSecretKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER);
        keyStore.load(null);
        if (keyStore.containsAlias(KEY_ALIAS)) {
            KeyStore.SecretKeyEntry entry = (KeyStore.SecretKeyEntry) keyStore.getEntry(KEY_ALIAS, null);
            if (entry != null) {
                return entry.getSecretKey();
            }
        }
        KeyGenerator keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build();
        keyGenerator.init(spec);
        return keyGenerator.generateKey();
    }
}
