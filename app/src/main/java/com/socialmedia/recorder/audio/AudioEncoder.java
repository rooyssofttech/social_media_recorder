package com.socialmedia.recorder.audio;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Hardware/framework AAC-LC encoder consuming internal PCM buffers and emitting AAC packets + AudioSpecificConfig.
 * Uses bounded queues to prevent memory leaks or unbounded latency.
 */
public class AudioEncoder {
    private static final String TAG = "AudioEncoder";
    private static final int PCM_QUEUE_CAPACITY = 48;

    public interface Listener {
        void onAudioConfig(@NonNull byte[] ascConfig);
        void onAudioEncoded(@NonNull byte[] aacData, long ptsUs);
        void onAudioEncoderError(@NonNull String error);
    }

    private static final class PcmFrame {
        final byte[] data;
        final int length;
        final long ptsUs;

        PcmFrame(byte[] data, int length, long ptsUs) {
            this.data = data;
            this.length = length;
            this.ptsUs = ptsUs;
        }
    }

    private final ArrayBlockingQueue<PcmFrame> pcmQueue = new ArrayBlockingQueue<>(PCM_QUEUE_CAPACITY);

    @Nullable
    private MediaCodec codec;
    @Nullable
    private Thread encodeThread;
    private volatile boolean running = false;
    private boolean configSent = false;
    private long lastPtsUs = -1L;

    public synchronized boolean start(int sampleRateHz, int bitrateBps, @NonNull Listener listener) {
        stop();
        pcmQueue.clear();
        configSent = false;
        lastPtsUs = -1L;

        try {
            MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRateHz, 2);
            format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            format.setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps);
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);

            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();

            running = true;
            encodeThread = new Thread(() -> runLoop(listener), "SMR-AudioEncoder");
            encodeThread.start();
            return true;
        } catch (Exception e) {
            Log.e(TAG, "Failed to start AAC AudioEncoder", e);
            releaseCodec();
            listener.onAudioEncoderError("AAC encoder initialization failed: " + e.getMessage());
            return false;
        }
    }

    public void enqueuePcm(@NonNull byte[] pcmBytes, int length, long ptsUs) {
        if (!running) {
            return;
        }
        PcmFrame frame = new PcmFrame(pcmBytes, length, ptsUs);
        if (!pcmQueue.offer(frame)) {
            // Drop oldest frame to bound memory & latency
            pcmQueue.poll();
            pcmQueue.offer(frame);
        }
    }

    private void runLoop(@NonNull Listener listener) {
        MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
        while (running && codec != null) {
            try {
                PcmFrame frame = pcmQueue.poll(15, TimeUnit.MILLISECONDS);
                if (frame != null) {
                    feedInputBuffer(frame);
                }
                drainOutputBuffers(bufferInfo, listener);
            } catch (InterruptedException ignored) {
                break;
            } catch (Exception e) {
                if (running) {
                    Log.e(TAG, "Audio encoding loop error", e);
                    listener.onAudioEncoderError("AAC encoding error: " + e.getMessage());
                }
                break;
            }
        }
    }

    private void feedInputBuffer(@NonNull PcmFrame frame) {
        if (codec == null) {
            return;
        }
        int inputIdx = codec.dequeueInputBuffer(5_000);
        if (inputIdx < 0) {
            return;
        }
        ByteBuffer inputBuffer = codec.getInputBuffer(inputIdx);
        if (inputBuffer == null) {
            return;
        }
        inputBuffer.clear();
        int copyLen = Math.min(frame.length, inputBuffer.remaining());
        inputBuffer.put(frame.data, 0, copyLen);
        long pts = Math.max(frame.ptsUs, lastPtsUs + 1L);
        lastPtsUs = pts;
        codec.queueInputBuffer(inputIdx, 0, copyLen, pts, 0);
    }

    private void drainOutputBuffers(@NonNull MediaCodec.BufferInfo info, @NonNull Listener listener) {
        if (codec == null) {
            return;
        }
        while (running) {
            int outIdx = codec.dequeueOutputBuffer(info, 0);
            if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                break;
            } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat outFormat = codec.getOutputFormat();
                ByteBuffer csd0 = outFormat.getByteBuffer("csd-0");
                if (csd0 != null && !configSent) {
                    byte[] asc = new byte[csd0.remaining()];
                    csd0.get(asc);
                    configSent = true;
                    listener.onAudioConfig(asc);
                }
            } else if (outIdx >= 0) {
                ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                if (outBuf != null && info.size > 0) {
                    outBuf.position(info.offset);
                    outBuf.limit(info.offset + info.size);
                    byte[] bytes = new byte[info.size];
                    outBuf.get(bytes);

                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        if (!configSent) {
                            configSent = true;
                            listener.onAudioConfig(bytes);
                        }
                    } else {
                        listener.onAudioEncoded(bytes, info.presentationTimeUs);
                    }
                }
                codec.releaseOutputBuffer(outIdx, false);
            }
        }
    }

    public synchronized void stop() {
        running = false;
        pcmQueue.clear();
        if (encodeThread != null) {
            encodeThread.interrupt();
            try {
                encodeThread.join(400);
            } catch (InterruptedException ignored) {
            }
            encodeThread = null;
        }
        releaseCodec();
    }

    private void releaseCodec() {
        if (codec != null) {
            try {
                codec.stop();
            } catch (Exception ignored) {
            }
            try {
                codec.release();
            } catch (Exception ignored) {
            }
            codec = null;
        }
    }
}
