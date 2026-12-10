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

    private final int audioMode;
    private final MediaProjection mediaProjection;
    private final MediaMuxerWrapper muxerWrapper;
    private final long startTimeNs;

    private AudioRecord playbackRecord;
    private AudioRecord micRecord;
    private MediaCodec encoder;

    private Thread captureThread;
    private Thread drainThread;

    private volatile boolean running = false;
    private int audioTrackIndex = -1;

    public AudioCaptureEncoder(int audioMode, MediaProjection mediaProjection,
                               MediaMuxerWrapper muxerWrapper, long startTimeNs) {
        this.audioMode = audioMode;
        this.mediaProjection = mediaProjection;
        this.muxerWrapper = muxerWrapper;
        this.startTimeNs = startTimeNs;
    }

    @SuppressLint("MissingPermission")
    public void start() throws IOException {
        int minBufSize = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        int bufferSize = Math.max(minBufSize * 2, BYTES_PER_FRAME * 4);

        if (audioMode == WatermarkSettings.AUDIO_INTERNAL
                || audioMode == WatermarkSettings.AUDIO_INTERNAL_AND_MIC) {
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
                || audioMode == WatermarkSettings.AUDIO_INTERNAL_AND_MIC) {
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
                if (bytesRead > 0) {
                    mixPcm16(playbackBuf, micBuf, mixedBuf, bytesRead);
                    feedEncoder(mixedBuf, bytesRead, false);
                }
            } else if (playbackRecord != null) {
                bytesRead = playbackRecord.read(playbackBuf, 0, BYTES_PER_FRAME);
                if (bytesRead > 0) {
                    feedEncoder(playbackBuf, bytesRead, false);
                }
            } else if (micRecord != null) {
                bytesRead = micRecord.read(micBuf, 0, BYTES_PER_FRAME);
                if (bytesRead > 0) {
                    feedEncoder(micBuf, bytesRead, false);
                }
            } else {
                break;
            }
        }

        feedEncoder(new byte[0], 0, true);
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
                long ptsUs = Math.max(0L, (System.nanoTime() - startTimeNs) / 1000L);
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
