package com.example.screenrecorder.social;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Supported social media live streaming platforms and their installed-app metadata.
 */
public enum SocialPlatform {
    FACEBOOK(
            "FACEBOOK",
            "Facebook",
            "rtmps://live-api-s.facebook.com:443/rtmp/",
            "https://www.facebook.com/live/producer",
            "fb://live",
            "com.facebook.auth.login",
            new String[]{"com.facebook.katana", "com.facebook.lite"},
            0xFF1877F2
    ),
    YOUTUBE(
            "YOUTUBE",
            "YouTube",
            "rtmp://a.rtmp.youtube.com/live2/",
            "https://studio.youtube.com/",
            "https://www.youtube.com/live",
            "com.google",
            new String[]{"com.google.android.youtube"},
            0xFFFF0000
    ),
    TWITTER_X(
            "TWITTER_X",
            "Twitter / X",
            "rtmp://ingest.pscp.tv:80/x/",
            "https://studio.x.com/",
            "twitter://broadcast",
            "com.twitter.android.auth.login",
            new String[]{"com.twitter.android"},
            0xFF1DA1F2
    );

    public final String key;
    public final String displayName;
    public final String defaultRtmpUrl;
    public final String studioUrl;
    public final String liveDeepLink;
    public final String systemAccountType;
    public final String[] packageNames;
    public final int brandColor;

    SocialPlatform(String key, String displayName, String defaultRtmpUrl, String studioUrl,
                   String liveDeepLink, String systemAccountType, String[] packageNames, int brandColor) {
        this.key = key;
        this.displayName = displayName;
        this.defaultRtmpUrl = defaultRtmpUrl;
        this.studioUrl = studioUrl;
        this.liveDeepLink = liveDeepLink;
        this.systemAccountType = systemAccountType;
        this.packageNames = packageNames;
        this.brandColor = brandColor;
    }

    @Nullable
    public String findInstalledPackage(Context context) {
        PackageManager pm = context.getPackageManager();
        for (String pkg : packageNames) {
            try {
                pm.getPackageInfo(pkg, 0);
                return pkg;
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }
        return null;
    }

    public boolean isAppInstalled(Context context) {
        return findInstalledPackage(context) != null;
    }

    @Nullable
    public Intent buildLaunchLiveIntent(Context context) {
        String installedPkg = findInstalledPackage(context);
        if (installedPkg != null) {
            Intent deepIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(liveDeepLink));
            deepIntent.setPackage(installedPkg);
            deepIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (deepIntent.resolveActivity(context.getPackageManager()) != null) {
                return deepIntent;
            }
            Intent launchIntent = context.getPackageManager().getLaunchIntentForPackage(installedPkg);
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                return launchIntent;
            }
        }
        Intent webIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(studioUrl));
        webIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return webIntent;
    }

    @NonNull
    public static SocialPlatform fromKey(String key) {
        if (key != null) {
            for (SocialPlatform p : values()) {
                if (p.key.equalsIgnoreCase(key)) {
                    return p;
                }
            }
        }
        return YOUTUBE;
    }
}
