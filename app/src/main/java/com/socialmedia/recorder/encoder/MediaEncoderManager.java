package com.socialmedia.recorder.encoder;

import android.os.SystemClock;
import android.view.Surface;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.socialmedia.recorder.audio.AudioEncoder;
import com.socialmedia.recorder.recording.ScreenRecordingConfig;

/**
 * Coordinates synchronized real-time H.264 VideoEncoder and AAC-LC AudioEncoder.
 * Produces encoded A/V configuration and frame packets strictly for live network streaming (NO MediaMuxer).
 */
public class MediaEncoderManager {

    public interface EncodedMediaSink {
        void onVideoCodecConfig(@NonNull byte[] sps, @NonNull byte[] pps);
        void onVideoFrame(@NonNull byte[] annexBData, long timestampMs, boolean isKeyFrame);
        void onAudioCodecConfig(@NonNull byte[] audioSpecificConfig);
        void onAudioFrame(@NonNull byte[] aacData, long timestampMs);
        void onEncoderError(@NonNull String message);
    }

    private final VideoEncoder videoEncoder = new VideoEncoder();
    private final AudioEncoder audioEncoder = new AudioEncoder();

    private long sessionStartElapsedNs = 0L;
    private volatile boolean started = false;
    private volatile boolean paused = false;

    @Nullable
    public synchronized Surface startEncoders(
            @NonNull ScreenRecordingConfig config,
            @NonNull EncodedMediaSink sink) {
        stopEncoders();
        sessionStartElapsedNs = SystemClock.elapsedRealtimeNanos();
        paused = false;

        Surface inputSurface = videoEncoder.prepareAndStart(config, sessionStartElapsedNs, new VideoEncoder.Listener() {
            @Override
            public void onVideoConfig(@NonNull byte[] sps, @NonNull byte[] pps) {
                sink.onVideoCodecConfig(sps, pps);
            }

            @Override
            public void onVideoEncoded(@NonNull byte[] annexBData, long ptsUs, boolean isKeyFrame) {
                sink.onVideoFrame(annexBData, ptsUs / 1000L, isKeyFrame);
            }

            @Override
            public void onVideoEncoderError(@NonNull String message) {
                sink.onEncoderError(message);
            }
        });

        if (inputSurface == null) {
            return null;
        }

        if (config.isInternalAudioEnabled()) {
            audioEncoder.start(config.getAudioSampleRateHz(), config.getAudioBitrateBps(), new AudioEncoder.Listener() {
                @Override
                public void onAudioConfig(@NonNull byte[] ascConfig) {
                    sink.onAudioCodecConfig(ascConfig);
                }

                @Override
                public void onAudioEncoded(@NonNull byte[] aacData, long ptsUs) {
                    sink.onAudioFrame(aacData, ptsUs / 1000L);
                }

                @Override
                public void onAudioEncoderError(@NonNull String error) {
                    sink.onEncoderError(error);
                }
            });
        }

        started = true;
        return inputSurface;
    }

    @Nullable
    public synchronized Surface reinitializeVideoEncoder(
            @NonNull ScreenRecordingConfig newConfig,
            @NonNull EncodedMediaSink sink) {
        if (!started) {
            return null;
        }
        return videoEncoder.prepareAndStart(newConfig, sessionStartElapsedNs, new VideoEncoder.Listener() {
            @Override
            public void onVideoConfig(@NonNull byte[] sps, @NonNull byte[] pps) {
                sink.onVideoCodecConfig(sps, pps);
            }

            @Override
            public void onVideoEncoded(@NonNull byte[] annexBData, long ptsUs, boolean isKeyFrame) {
                sink.onVideoFrame(annexBData, ptsUs / 1000L, isKeyFrame);
            }

            @Override
            public void onVideoEncoderError(@NonNull String message) {
                sink.onEncoderError(message);
            }
        });
    }

    public void pushInternalAudioPcm(@NonNull byte[] pcmBytes, int length, long ptsUs) {
        if (started && !paused) {
            audioEncoder.enqueuePcm(pcmBytes, length, ptsUs);
        }
    }

    public void setPaused(boolean paused) {
        this.paused = paused;
        videoEncoder.setPaused(paused);
    }

    public void requestKeyFrame() {
        videoEncoder.requestSyncFrame();
    }

    public long getSessionStartElapsedNs() {
        return sessionStartElapsedNs;
    }

    public synchronized void stopEncoders() {
        started = false;
        videoEncoder.stop();
        audioEncoder.stop();
    }
}
