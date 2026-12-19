package com.example.screenrecorder.recorder;

import android.annotation.SuppressLint;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.util.Log;

import com.example.screenrecorder.settings.WatermarkSettings;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Captures internal playback audio (movies, media, games) using
 * {@link AudioPlaybackCaptureConfiguration} and/or microphone audio,
 * encoding to AAC for muxing into the recorded MP4.
 */
public class AudioCaptureEncoder {

    private static final String TAG = "AudioCaptureEncoder";
    private static final int SAMPLE_RATE = 44100;
    private static final int CHANNEL_COUNT = 2;
    private static final int BIT_RATE = 128_000;
    private static final int SAMPLES_PER_FRAME = 1024;
    private static final int BYTES_PER_FRAME = SAMPLES_PER_FRAME * CHANNEL_COUNT * 2; // 16-bit PCM stereo
    private static final int PITCH_WINDOW_FRAMES = 2048;
    private static final int PITCH_WINDOW_MASK = PITCH_WINDOW_FRAMES - 1;
    private static final float DEFAULT_PITCH_SHIFT = 1.045f; // +4.5% voice & audio tune shift

    private final int audioMode;
    private final MediaProjection mediaProjection;
    private final MediaMuxerWrapper muxerWrapper;
    private final long startTimeNs;
    private final float pitchShiftFactor;

    private final float[] ringLeft = new float[PITCH_WINDOW_FRAMES];
    private final float[] ringRight = new float[PITCH_WINDOW_FRAMES];
    private int ringWritePos = 0;
    private float pitchPhase = 0.0f;

    private AudioRecord playbackRecord;
    private AudioRecord micRecord;
    private MediaCodec encoder;

    private Thread captureThread;
    private Thread drainThread;

    private volatile boolean running = false;
    private volatile boolean paused = false;
    private long pauseStartNs = 0L;
    private long totalPausedNs = 0L;
    private int audioTrackIndex = -1;

    public AudioCaptureEncoder(int audioMode, MediaProjection mediaProjection,
                               MediaMuxerWrapper muxerWrapper, long startTimeNs,
                               boolean creatorTransformEnabled) {
        this.audioMode = audioMode;
        this.mediaProjection = mediaProjection;
        this.muxerWrapper = muxerWrapper;
        this.startTimeNs = startTimeNs;
        this.pitchShiftFactor = creatorTransformEnabled ? DEFAULT_PITCH_SHIFT : 1.0f;
    }

    @SuppressLint("MissingPermission")
    public void start() throws IOException {
        int minBufSize = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        int bufferSize = Math.max(minBufSize * 2, BYTES_PER_FRAME * 4);

        boolean wantsInternal = (audioMode == WatermarkSettings.AUDIO_INTERNAL
                || audioMode == WatermarkSettings.AUDIO_INTERNAL_AND_MIC);
        boolean canCaptureInternal = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;

        if (wantsInternal && canCaptureInternal) {
            AudioPlaybackCaptureConfiguration config =
                    new AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                            .build();

            playbackRecord = new AudioRecord.Builder()
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                            .build())
                    .setBufferSizeInBytes(bufferSize)
                    .setAudioPlaybackCaptureConfig(config)
                    .build();
        }

        if (audioMode == WatermarkSettings.AUDIO_MIC
                || audioMode == WatermarkSettings.AUDIO_INTERNAL_AND_MIC
                || (wantsInternal && !canCaptureInternal)) {
            int micMinBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            int micBufSize = Math.max(micMinBuf * 2, BYTES_PER_FRAME * 4);
            micRecord = new AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    micBufSize);
        }

        MediaFormat format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, CHANNEL_COUNT);
        format.setInteger(MediaFormat.KEY_AAC_PROFILE,
                MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        format.setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE);
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, BYTES_PER_FRAME * 2);

        encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        encoder.start();

        running = true;

        if (playbackRecord != null && playbackRecord.getState() == AudioRecord.STATE_INITIALIZED) {
            playbackRecord.startRecording();
        }
        if (micRecord != null && micRecord.getState() == AudioRecord.STATE_INITIALIZED) {
            micRecord.startRecording();
        }

        captureThread = new Thread(this::captureLoop, "AudioCaptureThread");
        drainThread = new Thread(this::drainEncoderLoop, "AudioDrainThread");
        captureThread.start();
        drainThread.start();
        Log.d(TAG, "AudioCaptureEncoder started with mode=" + audioMode);
    }

    public synchronized void setPaused(boolean pause) {
        if (pause && !paused) {
            paused = true;
            pauseStartNs = System.nanoTime();
        } else if (!pause && paused) {
            totalPausedNs += Math.max(0L, System.nanoTime() - pauseStartNs);
            paused = false;
        }
    }

    private void captureLoop() {
        byte[] playbackBuf = new byte[BYTES_PER_FRAME];
        byte[] micBuf = new byte[BYTES_PER_FRAME];
        byte[] mixedBuf = new byte[BYTES_PER_FRAME];

        while (running) {
            int bytesRead = 0;
            if (playbackRecord != null && micRecord != null) {
                int pRead = playbackRecord.read(playbackBuf, 0, BYTES_PER_FRAME);
                int mRead = micRecord.read(micBuf, 0, BYTES_PER_FRAME);
                bytesRead = Math.max(0, Math.min(pRead, mRead));
                if (bytesRead > 0 && !paused) {
                    mixPcm16(playbackBuf, micBuf, mixedBuf, bytesRead);
                    applySubtlePitchShift(mixedBuf, bytesRead);
                    feedEncoder(mixedBuf, bytesRead, false);
                }
            } else if (playbackRecord != null) {
                bytesRead = playbackRecord.read(playbackBuf, 0, BYTES_PER_FRAME);
                if (bytesRead > 0 && !paused) {
                    applySubtlePitchShift(playbackBuf, bytesRead);
                    feedEncoder(playbackBuf, bytesRead, false);
                }
            } else if (micRecord != null) {
                bytesRead = micRecord.read(micBuf, 0, BYTES_PER_FRAME);
                if (bytesRead > 0 && !paused) {
                    applySubtlePitchShift(micBuf, bytesRead);
                    feedEncoder(micBuf, bytesRead, false);
                }
            } else {
                break;
            }
        }

        feedEncoder(new byte[0], 0, true);
    }

    /**
     * Applies a subtle (+2.5%) real-time time-domain pitch/tune shift using a
     * dual-tap crossfaded delay line so the recorded audio tune differs slightly
     * from the source video while preserving duration and A/V sync.
     */
    private void applySubtlePitchShift(byte[] pcm, int byteCount) {
        if (Math.abs(pitchShiftFactor - 1.0f) < 0.001f) {
            return;
        }
        int frames = byteCount / 4; // 2 channels * 2 bytes per sample
        float maxDelay = PITCH_WINDOW_FRAMES - 4.0f;
        float phaseStep = (1.0f - pitchShiftFactor) / maxDelay;

        for (int f = 0; f < frames; f++) {
            int offset = f * 4;
            short inL = (short) ((pcm[offset] & 0xFF) | (pcm[offset + 1] << 8));
            short inR = (short) ((pcm[offset + 2] & 0xFF) | (pcm[offset + 3] << 8));

            ringLeft[ringWritePos] = inL;
            ringRight[ringWritePos] = inR;

            float phase0 = pitchPhase;
            float phase1 = phase0 + 0.5f;
            if (phase1 >= 1.0f) {
                phase1 -= 1.0f;
            }

            float delay0 = 1.0f + phase0 * maxDelay;
            float delay1 = 1.0f + phase1 * maxDelay;

            float w0 = 1.0f - Math.abs(2.0f * phase0 - 1.0f);
            float w1 = 1.0f - w0;

            float outL = readInterpolated(ringLeft, delay0) * w0
                    + readInterpolated(ringLeft, delay1) * w1;
            float outR = readInterpolated(ringRight, delay0) * w0
                    + readInterpolated(ringRight, delay1) * w1;

            short clampedL = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(outL)));
            short clampedR = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(outR)));

            pcm[offset] = (byte) (clampedL & 0xFF);
            pcm[offset + 1] = (byte) ((clampedL >> 8) & 0xFF);
            pcm[offset + 2] = (byte) (clampedR & 0xFF);
            pcm[offset + 3] = (byte) ((clampedR >> 8) & 0xFF);

            ringWritePos = (ringWritePos + 1) & PITCH_WINDOW_MASK;
            pitchPhase += phaseStep;
            if (pitchPhase < 0.0f) {
                pitchPhase += 1.0f;
            } else if (pitchPhase >= 1.0f) {
                pitchPhase -= 1.0f;
            }
        }
    }

    private float readInterpolated(float[] ring, float delay) {
        float readPos = ringWritePos - delay;
        int idx0 = ((int) Math.floor(readPos)) & PITCH_WINDOW_MASK;
        int idx1 = (idx0 + 1) & PITCH_WINDOW_MASK;
        float frac = readPos - (float) Math.floor(readPos);
        return ring[idx0] + (ring[idx1] - ring[idx0]) * frac;
    }

    private static void mixPcm16(byte[] a, byte[] b, byte[] out, int byteCount) {
        ByteBuffer ba = ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer bo = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN);
        int samples = byteCount / 2;
        for (int i = 0; i < samples; i++) {
            int sum = ba.getShort(i * 2) + bb.getShort(i * 2);
            short clamped = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, sum));
            bo.putShort(i * 2, clamped);
        }
    }

    private void feedEncoder(byte[] data, int length, boolean endOfStream) {
        if (encoder == null) {
            return;
        }
        try {
            int inputIndex = encoder.dequeueInputBuffer(10_000);
            if (inputIndex >= 0) {
                ByteBuffer inputBuf = encoder.getInputBuffer(inputIndex);
                if (inputBuf != null) {
                    inputBuf.clear();
                    if (length > 0) {
                        inputBuf.put(data, 0, length);
                    }
                }
                long ptsUs = Math.max(0L, (System.nanoTime() - startTimeNs - totalPausedNs) / 1000L);
                int flags = endOfStream ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0;
                encoder.queueInputBuffer(inputIndex, 0, length, ptsUs, flags);
            }
        } catch (IllegalStateException e) {
            Log.w(TAG, "feedEncoder state error", e);
        }
    }

    private void drainEncoderLoop() {
        MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
        while (true) {
            int outputIndex;
            try {
                outputIndex = encoder.dequeueOutputBuffer(bufferInfo, 10_000);
            } catch (IllegalStateException e) {
                break;
            }

            if (outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!running) {
                    continue;
                }
            } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat newFormat = encoder.getOutputFormat();
                audioTrackIndex = muxerWrapper.addTrack(newFormat, false);
                muxerWrapper.waitForStart(5000);
            } else if (outputIndex >= 0) {
                ByteBuffer encodedData = encoder.getOutputBuffer(outputIndex);
                if (encodedData != null) {
                    if ((bufferInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        bufferInfo.size = 0;
                    }
                    if (bufferInfo.size > 0 && muxerWrapper.isStarted() && audioTrackIndex >= 0) {
                        encodedData.position(bufferInfo.offset);
                        encodedData.limit(bufferInfo.offset + bufferInfo.size);
                        muxerWrapper.writeSampleData(audioTrackIndex, encodedData, bufferInfo);
                    }
                }
                encoder.releaseOutputBuffer(outputIndex, false);
                if ((bufferInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    break;
                }
            }
        }
        muxerWrapper.notifyTrackEnded();
    }

    public void stop() {
        running = false;
        if (captureThread != null) {
            try {
                captureThread.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (drainThread != null) {
            try {
                drainThread.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (playbackRecord != null) {
            try {
                playbackRecord.stop();
            } catch (Exception ignored) {
            }
            playbackRecord.release();
            playbackRecord = null;
        }
        if (micRecord != null) {
            try {
                micRecord.stop();
            } catch (Exception ignored) {
            }
            micRecord.release();
            micRecord = null;
        }
        if (encoder != null) {
            try {
                encoder.stop();
            } catch (Exception ignored) {
            }
            try {
                encoder.release();
            } catch (Exception ignored) {
            }
            encoder = null;
        }
    }
}
