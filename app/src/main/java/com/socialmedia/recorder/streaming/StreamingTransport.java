package com.socialmedia.recorder.streaming;

import androidx.annotation.NonNull;

/**
 * Abstraction for live broadcast transport protocols (RTMP / RTMPS).
 */
public interface StreamingTransport {

    interface Listener {
        void onConnecting(@NonNull String endpointSummary);
        void onStartingStream();
        void onLiveConfirmed();
        void onUploadMetrics(int uploadBitrateKbps, long droppedFrames, long videoSent, long audioSent);
        void onTransportDisconnected(@NonNull String reason, boolean recoverable);
        void onTransportError(@NonNull String errorMessage, boolean recoverable);
    }

    void connect(@NonNull StreamingConfig config, @NonNull Listener listener);

    void sendVideoConfig(@NonNull byte[] sps, @NonNull byte[] pps);

    void sendVideoFrame(@NonNull byte[] annexBData, long timestampMs, boolean isKeyFrame);

    void sendAudioConfig(@NonNull byte[] audioSpecificConfig);

    void sendAudioFrame(@NonNull byte[] aacData, long timestampMs);

    boolean isPublishConfirmed();

    void disconnectImmediately();
}
