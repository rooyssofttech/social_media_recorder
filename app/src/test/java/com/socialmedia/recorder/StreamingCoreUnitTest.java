package com.socialmedia.recorder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.socialmedia.recorder.models.StreamingPlatform;
import com.socialmedia.recorder.models.UserSettings;
import com.socialmedia.recorder.overlay.FloatingOverlayController;
import com.socialmedia.recorder.recording.ScreenRecordingConfig;
import com.socialmedia.recorder.streaming.StreamingConfig;
import com.socialmedia.recorder.streaming.StreamingStatus;

import org.junit.Test;

public class StreamingCoreUnitTest {

    @Test
    public void screenRecordingConfig_alignsEvenDimensionsForPortrait() {
        UserSettings settings = new UserSettings();
        settings.setVideoWidth(1280);
        settings.setVideoHeight(720);
        settings.setFps(30);

        ScreenRecordingConfig cfg = ScreenRecordingConfig.fromSettings(settings, 1080, 2400, 420);
        assertEquals(0, cfg.getWidth() % 2);
        assertEquals(0, cfg.getHeight() % 2);
        assertTrue(cfg.getHeight() > cfg.getWidth());
        assertEquals(30, cfg.getFps());
    }

    @Test
    public void streamingConfig_masksStreamKeyInDestinationSummary() {
        StreamingConfig config = new StreamingConfig(
                StreamingPlatform.FACEBOOK_LIVE,
                "rtmps://live-api-s.facebook.com:443/rtmp/",
                "FB-secret-key-9999",
                "Test Broadcast",
                1280,
                720,
                30,
                2_500_000,
                128_000,
                44_100,
                true,
                true,
                3
        );
        String masked = config.getMaskedDestination();
        assertFalse(masked.contains("9999"));
        assertTrue(masked.contains("rtmps://live-api-s.facebook.com:443/rtmp/"));
    }

    @Test
    public void formatDuration_formatsMinutesAndHoursCorrectly() {
        assertEquals("00:05", FloatingOverlayController.formatDuration(5));
        assertEquals("01:05", FloatingOverlayController.formatDuration(65));
        assertEquals("01:01:05", FloatingOverlayController.formatDuration(3665));
    }

    @Test
    public void streamingStatus_idleIsNotActiveLive() {
        assertFalse(StreamingStatus.IDLE.isStreamingOrStarting());
        assertFalse(StreamingStatus.STOPPED.isActiveLive());
        assertTrue(StreamingStatus.LIVE.isActiveLive());
        assertTrue(StreamingStatus.CONNECTING.isStreamingOrStarting());
    }
}
