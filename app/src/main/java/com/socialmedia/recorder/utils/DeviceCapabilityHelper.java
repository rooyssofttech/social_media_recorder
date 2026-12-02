package com.socialmedia.recorder.utils;

import android.content.Context;
import android.graphics.Rect;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.Range;
import android.view.WindowManager;
import android.view.WindowMetrics;

import androidx.annotation.NonNull;

/**
 * Inspects device display bounds and hardware MediaCodec capabilities for 720p/1080p and 24/30/60 FPS selection.
 */
public final class DeviceCapabilityHelper {

    private DeviceCapabilityHelper() {
    }

    @NonNull
    public static int[] getDisplayMetricsPx(@NonNull Context context) {
        WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) {
            return new int[]{1280, 720, DisplayMetrics.DENSITY_HIGH};
        }
        int density = context.getResources().getDisplayMetrics().densityDpi;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowMetrics metrics = wm.getCurrentWindowMetrics();
            Rect bounds = metrics.getBounds();
            return new int[]{bounds.width(), bounds.height(), density};
        }
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        return new int[]{dm.widthPixels, dm.heightPixels, dm.densityDpi};
    }

    public static boolean is1080pAvcSupported() {
        return isResolutionAndFpsSupported(1920, 1080, 30);
    }

    public static boolean is60FpsAvcSupported(int width, int height) {
        return isResolutionAndFpsSupported(width, height, 60);
    }

    public static boolean isResolutionAndFpsSupported(int width, int height, int fps) {
        MediaCodecList list = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
        for (MediaCodecInfo info : list.getCodecInfos()) {
            if (!info.isEncoder()) {
                continue;
            }
            for (String type : info.getSupportedTypes()) {
                if (MediaFormat.MIMETYPE_VIDEO_AVC.equalsIgnoreCase(type)) {
                    try {
                        MediaCodecInfo.CodecCapabilities caps = info.getCapabilitiesForType(type);
                        MediaCodecInfo.VideoCapabilities videoCaps = caps.getVideoCapabilities();
                        if (videoCaps != null && videoCaps.areSizeAndRateSupported(width, height, fps)) {
                            return true;
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return false;
    }

    public static int clampFpsForAvc(int requestedFps, int width, int height) {
        if (requestedFps == 60 && !is60FpsAvcSupported(width, height)) {
            return 30;
        }
        return requestedFps;
    }

    @NonNull
    public static String getMaxSupportedResolutionSummary() {
        boolean hd1080 = is1080pAvcSupported();
        boolean fps60 = is60FpsAvcSupported(1280, 720);
        return (hd1080 ? "Up to 1080p" : "Up to 720p") + " • " + (fps60 ? "24/30/60 FPS" : "24/30 FPS");
    }

    @NonNull
    public static Range<Integer> getSupportedAudioSampleRateRange() {
        return new Range<>(44100, 48000);
    }
}
