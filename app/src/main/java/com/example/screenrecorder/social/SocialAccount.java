package com.example.screenrecorder.social;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;

/**
 * Represents a connected social media account for live streaming.
 */
public class SocialAccount {
    public String id;
    public SocialPlatform platform;
    public String accountName;
    public String rtmpUrl;
    public String streamKey;
    public boolean usesInstalledApp;
    public boolean isDefault;

    public SocialAccount() {
        this.id = UUID.randomUUID().toString();
    }

    public SocialAccount(SocialPlatform platform, String accountName, String rtmpUrl,
                         String streamKey, boolean usesInstalledApp, boolean isDefault) {
        this.id = UUID.randomUUID().toString();
        this.platform = platform;
        this.accountName = accountName;
        this.rtmpUrl = (rtmpUrl == null || rtmpUrl.trim().isEmpty())
                ? platform.defaultRtmpUrl : rtmpUrl.trim();
        this.streamKey = streamKey == null ? "" : streamKey.trim();
        this.usesInstalledApp = usesInstalledApp;
        this.isDefault = isDefault;
    }

    public boolean hasStreamKey() {
        return streamKey != null && !streamKey.trim().isEmpty();
    }

    public JSONObject toJson() throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("id", id);
        obj.put("platform", platform.key);
        obj.put("accountName", accountName);
        obj.put("rtmpUrl", rtmpUrl);
        obj.put("streamKey", streamKey);
        obj.put("usesInstalledApp", usesInstalledApp);
        obj.put("isDefault", isDefault);
        return obj;
    }

    public static SocialAccount fromJson(JSONObject obj) throws JSONException {
        SocialAccount acc = new SocialAccount();
        acc.id = obj.optString("id", UUID.randomUUID().toString());
        acc.platform = SocialPlatform.fromKey(obj.optString("platform"));
        acc.accountName = obj.optString("accountName", "");
        acc.rtmpUrl = obj.optString("rtmpUrl", acc.platform.defaultRtmpUrl);
        acc.streamKey = obj.optString("streamKey", "");
        acc.usesInstalledApp = obj.optBoolean("usesInstalledApp", !acc.hasStreamKey());
        acc.isDefault = obj.optBoolean("isDefault", false);
        return acc;
    }
}
