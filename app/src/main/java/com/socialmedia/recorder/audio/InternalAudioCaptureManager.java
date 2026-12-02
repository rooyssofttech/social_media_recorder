package com.socialmedia.recorder.audio;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Arrays;

/**
 * Captures supported internal device playback audio using AudioPlaybackCapture API (Android 10+).
 * Does NOT use microphone input or RECORD_AUDIO permission.
 */
public class InternalAudioCaptureManager {
    private static final String TAG = "InternalAudioCapture";
    public static final String UNAVAILABLE_MESSAGE =
            "Internal audio capture is unavailable for this application or media source.";

    public interface PcmConsumer {
        void onPcmData(@NonNull byte[] pcmBytes, int length, long presentationTimeUs);
        void onAudioStatusChanged(boolean active, @NonNull String statusMessage);
    }

    @Nullable
    private AudioRecord audioRecord;
    @Nullable
    private Thread captureThread;
    private volatile boolean running = false;
    private volatile boolean paused = false;
    private volatile boolean unavailableReported = false;

    public synchronized boolean startCapture(
            @NonNull MediaProjection projection,
            int sampleRateHz,
            long sessionStartElapsedNs,
            @NonNull PcmConsumer consumer) {
        stopCapture();
        unavailableReported = false;
        paused = false;

        try {
            AudioPlaybackCaptureConfiguration playbackConfig =
                    new AudioPlaybackCaptureConfiguration.Builder(projection)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                            .build();

            int channelMask = AudioFormat.CHANNEL_IN_STEREO;
            int encoding = AudioFormat.ENCODING_PCM_16BIT;
            int minBufferSize = AudioRecord.getMinBufferSize(sampleRateHz, channelMask, encoding);
            if (minBufferSize <= 0) {
                minBufferSize = sampleRateHz * 4 / 10;
            }
            final int readChunkSize = 4096; // 1024 stereo 16-bit frames
            int bufferSize = Math.max(minBufferSize * 2, readChunkSize * 4);

            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(encoding)
                    .setSampleRate(sampleRateHz)
                    .setChannelMask(channelMask)
                    .build();

            audioRecord = new AudioRecord.Builder()
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferSize)
                    .setAudioPlaybackCaptureConfig(playbackConfig)
                    .build();

            if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
                releaseAudioRecord();
                consumer.onAudioStatusChanged(false, UNAVAILABLE_MESSAGE);
                return false;
            }

            audioRecord.startRecording();
            if (audioRecord.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                releaseAudioRecord();
                consumer.onAudioStatusChanged(false, UNAVAILABLE_MESSAGE);
                return false;
            }

            running = true;
            consumer.onAudioStatusChanged(true, "Capturing Internal Audio (Stereo " + sampleRateHz + " Hz)");

            captureThread = new Thread(() -> captureLoop(readChunkSize, sessionStartElapsedNs, consumer),
                    "SMR-InternalAudio");
            captureThread.setPriority(Thread.MAX_PRIORITY);
            captureThread.start();
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "Unable to initialize internal audio capture", t);
            releaseAudioRecord();
            consumer.onAudioStatusChanged(false, UNAVAILABLE_MESSAGE);
            return false;
        }
    }

    private void captureLoop(int chunkSize, long sessionStartElapsedNs, @NonNull PcmConsumer consumer) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        byte[] buffer = new byte[chunkSize];
        byte[] silentBuffer = new byte[chunkSize];
        int consecutiveZeroOrErrorReads = 0;

        while (running && audioRecord != null) {
            int read = audioRecord.read(buffer, 0, buffer.length);
            if (read > 0) {
                long ptsUs = Math.max(0L, (SystemClock.elapsedRealtimeNanos() - sessionStartElapsedNs) / 1000L);
                if (paused) {
                    Arrays.fill(silentBuffer, (byte) 0);
                    consumer.onPcmData(silentBuffer, read, ptsUs);
                } else {
                    boolean allZero = isLikelySilent(buffer, read);
                    if (allZero) {
                        consecutiveZeroOrErrorReads++;
                    } else {
                        consecutiveZeroOrErrorReads = 0;
                        if (unavailableReported) {
                            unavailableReported = false;
                            consumer.onAudioStatusChanged(true, "Capturing Internal Audio");
                        }
                    }
                    byte[] copy = Arrays.copyOf(buffer, read);
                    consumer.onPcmData(copy, read, ptsUs);
                }
            } else if (read < 0) {
                consecutiveZeroOrErrorReads++;
                if (consecutiveZeroOrErrorReads > 10 && !unavailableReported) {
                    unavailableReported = true;
                    consumer.onAudioStatusChanged(false, UNAVAILABLE_MESSAGE);
                }
            }
        }
    }

    private boolean isLikelySilent(byte[] buf, int length) {
        int step = Math.max(2, length / 32);
        for (int i = 0; i < length; i += step) {
            if (buf[i] != 0) {
                return false;
            }
        }
        return true;
    }

    public void setPaused(boolean paused) {
        this.paused = paused;
    }

    public boolean isRunning() {
        return running;
    }

    public synchronized void stopCapture() {
        running = false;
        if (captureThread != null) {
            captureThread.interrupt();
            try {
                captureThread.join(400);
            } catch (InterruptedException ignored) {
            }
            captureThread = null;
        }
        releaseAudioRecord();
    }

    private void releaseAudioRecord() {
        if (audioRecord != null) {
            try {
                if (audioRecord.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                    audioRecord.stop();
                }
            } catch (Exception ignored) {
            }
            try {
                audioRecord.release();
            } catch (Exception ignored) {
            }
            audioRecord = null;
        }
    }
}
