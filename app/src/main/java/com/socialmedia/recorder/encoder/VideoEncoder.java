package com.socialmedia.recorder.encoder;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.socialmedia.recorder.recording.ScreenRecordingConfig;

import java.nio.ByteBuffer;

/**
 * Hardware-accelerated H.264/AVC MediaCodec encoder accepting zero-copy Surface input from VirtualDisplay.
 * Extracts SPS/PPS codec configuration and Annex-B access units in real time.
 */
public class VideoEncoder {
    private static final String TAG = "VideoEncoder";

    public interface Listener {
        void onVideoConfig(@NonNull byte[] sps, @NonNull byte[] pps);
        void onVideoEncoded(@NonNull byte[] annexBData, long ptsUs, boolean isKeyFrame);
        void onVideoEncoderError(@NonNull String message);
    }

    @Nullable
    private MediaCodec codec;
    @Nullable
    private Surface inputSurface;
    @Nullable
    private Thread drainThread;

    private volatile boolean running = false;
    private volatile boolean paused = false;
    private long sessionStartElapsedNs;
    private long pauseStartedNs = 0L;
    private long pausedAccumulatedNs = 0L;
    private long lastEmittedPtsUs = -1L;

    @Nullable
    public synchronized Surface prepareAndStart(
            @NonNull ScreenRecordingConfig config,
            long sessionStartElapsedNs,
            @NonNull Listener listener) {
        stop();
        this.sessionStartElapsedNs = sessionStartElapsedNs;
        this.paused = false;
        this.pausedAccumulatedNs = 0L;
        this.lastEmittedPtsUs = -1L;

        try {
            MediaFormat format = MediaFormat.createVideoFormat(
                    MediaFormat.MIMETYPE_VIDEO_AVC,
                    config.getWidth(),
                    config.getHeight());
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            format.setInteger(MediaFormat.KEY_BIT_RATE, config.getVideoBitrateBps());
            format.setInteger(MediaFormat.KEY_FRAME_RATE, config.getFps());
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, config.getKeyframeIntervalSec());
            format.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
            // Repeat previous frame if screen content is static so live stream stays smooth
            format.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L);

            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            inputSurface = codec.createInputSurface();
            codec.start();

            running = true;
            drainThread = new Thread(() -> drainLoop(listener), "SMR-VideoEncoder");
            drainThread.start();
            return inputSurface;
        } catch (Exception e) {
            Log.e(TAG, "Failed to start H.264 VideoEncoder", e);
            releaseCodec();
            listener.onVideoEncoderError("H.264 VideoEncoder failed: " + e.getMessage());
            return null;
        }
    }

    public void requestSyncFrame() {
        if (codec != null && running) {
            try {
                Bundle params = new Bundle();
                params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                codec.setParameters(params);
            } catch (Exception ignored) {
            }
        }
    }

    public synchronized void setPaused(boolean paused) {
        if (this.paused == paused) {
            return;
        }
        long now = SystemClock.elapsedRealtimeNanos();
        if (paused) {
            pauseStartedNs = now;
        } else if (pauseStartedNs > 0L) {
            pausedAccumulatedNs += (now - pauseStartedNs);
            pauseStartedNs = 0L;
            requestSyncFrame();
        }
        this.paused = paused;
    }

    private void drainLoop(@NonNull Listener listener) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        byte[] cachedSps = null;
        byte[] cachedPps = null;

        while (running && codec != null) {
            try {
                int outIdx = codec.dequeueOutputBuffer(info, 15_000);
                if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    continue;
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat outFormat = codec.getOutputFormat();
                    byte[] sps = extractCsd(outFormat.getByteBuffer("csd-0"));
                    byte[] pps = extractCsd(outFormat.getByteBuffer("csd-1"));
                    if (sps != null && pps != null) {
                        cachedSps = stripStartCode(sps);
                        cachedPps = stripStartCode(pps);
                        listener.onVideoConfig(cachedSps, cachedPps);
                    }
                } else if (outIdx >= 0) {
                    ByteBuffer buf = codec.getOutputBuffer(outIdx);
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset);
                        buf.limit(info.offset + info.size);
                        byte[] data = new byte[info.size];
                        buf.get(data);

                        if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            byte[][] spsPps = parseCombinedCsd(data);
                            if (spsPps[0] != null) cachedSps = spsPps[0];
                            if (spsPps[1] != null) cachedPps = spsPps[1];
                            if (cachedSps != null && cachedPps != null) {
                                listener.onVideoConfig(cachedSps, cachedPps);
                            }
                        } else if (!paused) {
                            long relPtsUs = Math.max(0L,
                                    (SystemClock.elapsedRealtimeNanos() - sessionStartElapsedNs - pausedAccumulatedNs) / 1000L);
                            if (relPtsUs <= lastEmittedPtsUs) {
                                relPtsUs = lastEmittedPtsUs + 1L;
                            }
                            lastEmittedPtsUs = relPtsUs;
                            boolean isKey = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                            listener.onVideoEncoded(data, relPtsUs, isKey);
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                }
            } catch (Exception e) {
                if (running) {
                    Log.e(TAG, "VideoEncoder drain error", e);
                    listener.onVideoEncoderError("H.264 encoding error: " + e.getMessage());
                }
                break;
            }
        }
    }

    @Nullable
    private byte[] extractCsd(@Nullable ByteBuffer buffer) {
        if (buffer == null) return null;
        ByteBuffer dup = buffer.duplicate();
        byte[] bytes = new byte[dup.remaining()];
        dup.get(bytes);
        return bytes;
    }

    private byte[] stripStartCode(@NonNull byte[] nal) {
        int offset = 0;
        if (nal.length >= 4 && nal[0] == 0 && nal[1] == 0 && nal[2] == 0 && nal[3] == 1) {
            offset = 4;
        } else if (nal.length >= 3 && nal[0] == 0 && nal[1] == 0 && nal[2] == 1) {
            offset = 3;
        }
        if (offset == 0) return nal;
        byte[] trimmed = new byte[nal.length - offset];
        System.arraycopy(nal, offset, trimmed, 0, trimmed.length);
        return trimmed;
    }

    private byte[][] parseCombinedCsd(@NonNull byte[] data) {
        byte[] sps = null;
        byte[] pps = null;
        int i = 0;
        int nalStart = -1;
        while (i <= data.length - 3) {
            boolean is4 = (i <= data.length - 4 && data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 0 && data[i + 3] == 1);
            boolean is3 = (data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 1);
            if (is4 || is3) {
                if (nalStart >= 0) {
                    byte[] nal = new byte[i - nalStart];
                    System.arraycopy(data, nalStart, nal, 0, nal.length);
                    if (nal.length > 0) {
                        int type = nal[0] & 0x1F;
                        if (type == 7) sps = nal;
                        else if (type == 8) pps = nal;
                    }
                }
                nalStart = i + (is4 ? 4 : 3);
                i = nalStart;
            } else {
                i++;
            }
        }
        if (nalStart >= 0 && nalStart < data.length) {
            byte[] nal = new byte[data.length - nalStart];
            System.arraycopy(data, nalStart, nal, 0, nal.length);
            if (nal.length > 0) {
                int type = nal[0] & 0x1F;
                if (type == 7) sps = nal;
                else if (type == 8) pps = nal;
            }
        }
        return new byte[][]{sps, pps};
    }

    public synchronized void stop() {
        running = false;
        if (drainThread != null) {
            drainThread.interrupt();
            try {
                drainThread.join(400);
            } catch (InterruptedException ignored) {
            }
            drainThread = null;
        }
        releaseCodec();
    }

    private void releaseCodec() {
        if (inputSurface != null) {
            try {
                inputSurface.release();
            } catch (Exception ignored) {
            }
            inputSurface = null;
        }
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
