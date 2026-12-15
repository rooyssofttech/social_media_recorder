package com.example.screenrecorder.recorder;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.util.Log;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Thread-safe wrapper around {@link MediaMuxer} that waits for all active tracks
 * (video and optional audio) to report their output format before starting.
 */
public class MediaMuxerWrapper {

    private static final String TAG = "MediaMuxerWrapper";

    private final MediaMuxer muxer;
    private final int expectedTrackCount;

    private int videoTrackIndex = -1;
    private int audioTrackIndex = -1;
    private MediaFormat videoFormat;
    private MediaFormat audioFormat;
    private final CopyOnWriteArrayList<RtmpLiveStreamer> liveStreamers = new CopyOnWriteArrayList<>();
    private int addedTracks = 0;
    private int endedTracks = 0;
    private boolean started = false;
    private boolean stopped = false;

    public MediaMuxerWrapper(String outputPath, boolean hasAudio) throws IOException {
        this.muxer = new MediaMuxer(outputPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        this.expectedTrackCount = hasAudio ? 2 : 1;
    }

    public synchronized int addTrack(MediaFormat format, boolean isVideo) {
        if (started || stopped) {
            return -1;
        }
        int trackIndex = muxer.addTrack(format);
        if (isVideo) {
            videoTrackIndex = trackIndex;
            videoFormat = format;
        } else {
            audioTrackIndex = trackIndex;
            audioFormat = format;
        }
        for (RtmpLiveStreamer streamer : liveStreamers) {
            streamer.setFormats(videoFormat, audioFormat);
        }
        addedTracks++;
        if (addedTracks == expectedTrackCount) {
            muxer.start();
            started = true;
            notifyAll();
            Log.d(TAG, "MediaMuxer started with " + addedTracks + " track(s)");
        }
        return trackIndex;
    }

    public synchronized boolean waitForStart(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!started && !stopped) {
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) {
                break;
            }
            try {
                wait(remaining);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return started;
    }

    public synchronized boolean isStarted() {
        return started;
    }

    public synchronized void writeSampleData(int trackIndex, ByteBuffer byteBuf,
                                            MediaCodec.BufferInfo bufferInfo) {
        if (!started || stopped || trackIndex < 0) {
            return;
        }
        muxer.writeSampleData(trackIndex, byteBuf, bufferInfo);
        if (!liveStreamers.isEmpty()) {
            boolean isVideo = (trackIndex == videoTrackIndex);
            for (RtmpLiveStreamer streamer : liveStreamers) {
                streamer.enqueueSample(isVideo, byteBuf, bufferInfo);
            }
        }
    }

    public synchronized void setLiveStreamer(RtmpLiveStreamer streamer) {
        liveStreamers.clear();
        if (streamer != null) {
            streamer.setFormats(videoFormat, audioFormat);
            liveStreamers.add(streamer);
        }
    }

    public synchronized void addLiveStreamer(RtmpLiveStreamer streamer) {
        if (streamer != null && !liveStreamers.contains(streamer)) {
            streamer.setFormats(videoFormat, audioFormat);
            liveStreamers.add(streamer);
        }
    }

    public synchronized void removeLiveStreamer(RtmpLiveStreamer streamer) {
        if (streamer != null) {
            liveStreamers.remove(streamer);
        }
    }

    public synchronized void clearLiveStreamers() {
        liveStreamers.clear();
    }

    public synchronized void notifyTrackEnded() {
        endedTracks++;
        if (endedTracks >= expectedTrackCount) {
            stopInternal();
        }
    }

    public synchronized void forceStop() {
        stopInternal();
    }

    private void stopInternal() {
        if (stopped) {
            return;
        }
        stopped = true;
        notifyAll();
        try {
            if (started) {
                muxer.stop();
            }
        } catch (Exception e) {
            Log.e(TAG, "Error stopping MediaMuxer", e);
        }
        try {
            muxer.release();
        } catch (Exception e) {
            Log.e(TAG, "Error releasing MediaMuxer", e);
        }
        Log.d(TAG, "MediaMuxer stopped and released");
    }

    public int getVideoTrackIndex() {
        return videoTrackIndex;
    }

    public int getAudioTrackIndex() {
        return audioTrackIndex;
    }
}
