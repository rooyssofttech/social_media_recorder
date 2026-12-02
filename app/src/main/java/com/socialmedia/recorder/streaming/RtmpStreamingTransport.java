package com.socialmedia.recorder.streaming;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Pure-Java RTMP / RTMPS client supporting:
 * - RTMP 1.0 C0/C1/C2 + S0/S1/S2 handshake over TCP or TLS (RTMPS)
 * - AMF0 connect, releaseStream, FCPublish, createStream, publish, @setDataFrame onMetaData
 * - FLV AVC sequence header + AVCC length-prefixed NAL frames, and FLV AAC sequence header + raw AAC frames
 * - Explicit wait for server NetStream.Publish.Start before confirming Live status
 * - Bounded async packet queue with backpressure frame dropping & real-time upload bitrate measurement
 *
 * Security: Stream keys and credentials are never written to logs.
 */
public class RtmpStreamingTransport implements StreamingTransport {
    private static final String TAG = "RtmpStreamingTransport";

    private static final int RTMP_HANDSHAKE_SIZE = 1536;
    private static final int OUTBOUND_CHUNK_SIZE = 4096;
    private static final int DEFAULT_INBOUND_CHUNK_SIZE = 128;
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int SOCKET_READ_TIMEOUT_MS = 15_000;
    private static final int MAX_SEND_QUEUE = 90;

    private static final int MSG_SET_CHUNK_SIZE = 1;
    private static final int MSG_ABORT = 2;
    private static final int MSG_ACK = 3;
    private static final int MSG_USER_CONTROL = 4;
    private static final int MSG_WINDOW_ACK_SIZE = 5;
    private static final int MSG_SET_PEER_BANDWIDTH = 6;
    private static final int MSG_AUDIO = 8;
    private static final int MSG_VIDEO = 9;
    private static final int MSG_DATA_AMF0 = 18;
    private static final int MSG_COMMAND_AMF0 = 20;

    private static final int CSID_PROTOCOL = 2;
    private static final int CSID_COMMAND = 3;
    private static final int CSID_AUDIO = 4;
    private static final int CSID_VIDEO = 6;

    private static final class QueuedPacket {
        final int csid;
        final int msgTypeId;
        final int msgStreamId;
        final long timestampMs;
        final byte[] payload;
        final boolean isVideo;
        final boolean isKeyFrame;
        final boolean isConfig;

        QueuedPacket(int csid, int msgTypeId, int msgStreamId, long timestampMs,
                     byte[] payload, boolean isVideo, boolean isKeyFrame, boolean isConfig) {
            this.csid = csid;
            this.msgTypeId = msgTypeId;
            this.msgStreamId = msgStreamId;
            this.timestampMs = timestampMs;
            this.payload = payload;
            this.isVideo = isVideo;
            this.isKeyFrame = isKeyFrame;
            this.isConfig = isConfig;
        }
    }

    private static final class ChunkAssembly {
        int csid;
        int timestamp;
        int timestampDelta;
        int messageLength;
        int messageTypeId;
        int messageStreamId;
        ByteArrayOutputStream buffer;
        int bytesRemaining;
    }

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean publishConfirmed = new AtomicBoolean(false);
    private final ArrayBlockingQueue<QueuedPacket> outboundQueue = new ArrayBlockingQueue<>(MAX_SEND_QUEUE);

    private final AtomicLong droppedFrames = new AtomicLong(0);
    private final AtomicLong videoFramesSent = new AtomicLong(0);
    private final AtomicLong audioFramesSent = new AtomicLong(0);
    private final AtomicLong bytesSentInWindow = new AtomicLong(0);

    @Nullable
    private Socket socket;
    @Nullable
    private DataInputStream inStream;
    @Nullable
    private OutputStream outStream;
    @Nullable
    private Thread connectAndSendThread;
    @Nullable
    private Thread readerThread;
    @Nullable
    private Listener listener;
    @Nullable
    private StreamingConfig currentConfig;

    private volatile int publishStreamId = 1;
    private volatile int inboundChunkSize = DEFAULT_INBOUND_CHUNK_SIZE;
    private volatile long lastAudioTimestampMs = 0L;
    private volatile long lastVideoTimestampMs = 0L;

    @Nullable
    private volatile byte[] cachedSps;
    @Nullable
    private volatile byte[] cachedPps;
    @Nullable
    private volatile byte[] cachedAsc;
    private volatile boolean sentVideoSeqHeader = false;
    private volatile boolean sentAudioSeqHeader = false;

    private final Object commandLock = new Object();
    @Nullable
    private Double pendingCreateStreamResult = null;
    private boolean connectResultReceived = false;
    private boolean connectSucceeded = false;
    @Nullable
    private String lastServerError = null;

    @Override
    public void connect(@NonNull StreamingConfig config, @NonNull Listener listener) {
        disconnectImmediately();

        this.currentConfig = config;
        this.listener = listener;
        this.running.set(true);
        this.publishConfirmed.set(false);
        this.sentVideoSeqHeader = false;
        this.sentAudioSeqHeader = false;
        this.droppedFrames.set(0);
        this.videoFramesSent.set(0);
        this.audioFramesSent.set(0);
        this.bytesSentInWindow.set(0);
        this.lastAudioTimestampMs = 0L;
        this.lastVideoTimestampMs = 0L;
        this.inboundChunkSize = DEFAULT_INBOUND_CHUNK_SIZE;
        this.outboundQueue.clear();
        this.connectResultReceived = false;
        this.connectSucceeded = false;
        this.pendingCreateStreamResult = null;
        this.lastServerError = null;

        connectAndSendThread = new Thread(() -> runTransportSession(config, listener), "SMR-RtmpSender");
        connectAndSendThread.start();
    }

    @Override
    public void sendVideoConfig(@NonNull byte[] sps, @NonNull byte[] pps) {
        this.cachedSps = sps;
        this.cachedPps = pps;
        if (running.get() && publishConfirmed.get() && !sentVideoSeqHeader) {
            enqueueVideoSequenceHeader(sps, pps);
        }
    }

    @Override
    public void sendVideoFrame(@NonNull byte[] annexBData, long timestampMs, boolean isKeyFrame) {
        if (!running.get() || !publishConfirmed.get()) {
            return;
        }
        if (!sentVideoSeqHeader && cachedSps != null && cachedPps != null) {
            enqueueVideoSequenceHeader(cachedSps, cachedPps);
        }
        if (!sentVideoSeqHeader) {
            return;
        }
        byte[] flvTag = buildAvcVideoTag(annexBData, isKeyFrame);
        if (flvTag == null) {
            return;
        }
        long safeTs = Math.max(timestampMs, lastVideoTimestampMs);
        lastVideoTimestampMs = safeTs;
        enqueueMediaPacket(new QueuedPacket(
                CSID_VIDEO, MSG_VIDEO, publishStreamId, safeTs, flvTag, true, isKeyFrame, false));
    }

    @Override
    public void sendAudioConfig(@NonNull byte[] audioSpecificConfig) {
        this.cachedAsc = audioSpecificConfig;
        if (running.get() && publishConfirmed.get() && !sentAudioSeqHeader) {
            enqueueAudioSequenceHeader(audioSpecificConfig);
        }
    }

    @Override
    public void sendAudioFrame(@NonNull byte[] aacData, long timestampMs) {
        if (!running.get() || !publishConfirmed.get()) {
            return;
        }
        if (!sentAudioSeqHeader && cachedAsc != null) {
            enqueueAudioSequenceHeader(cachedAsc);
        }
        if (!sentAudioSeqHeader) {
            return;
        }
        byte[] stripped = stripAdtsHeaderIfPresent(aacData);
        byte[] flvAudio = new byte[2 + stripped.length];
        flvAudio[0] = (byte) 0xAF; // AAC, 44kHz, 16-bit, stereo
        flvAudio[1] = 0x01;        // Raw AAC frame data
        System.arraycopy(stripped, 0, flvAudio, 2, stripped.length);

        long safeTs = Math.max(timestampMs, lastAudioTimestampMs);
        lastAudioTimestampMs = safeTs;
        enqueueMediaPacket(new QueuedPacket(
                CSID_AUDIO, MSG_AUDIO, publishStreamId, safeTs, flvAudio, false, false, false));
    }

    @Override
    public boolean isPublishConfirmed() {
        return running.get() && publishConfirmed.get();
    }

    @Override
    public void disconnectImmediately() {
        boolean wasRunning = running.getAndSet(false);
        boolean wasPublished = publishConfirmed.getAndSet(false);

        if (wasRunning && wasPublished && outStream != null) {
            try {
                writeCommandPacket(CSID_COMMAND, 0, "FCUnpublish", 0.0, currentConfig != null ? currentConfig.getStreamKey() : "");
                writeCommandPacket(CSID_COMMAND, publishStreamId, "deleteStream", 0.0, (double) publishStreamId);
                outStream.flush();
            } catch (Exception ignored) {
            }
        }

        outboundQueue.clear();
        closeSocketQuietly();

        if (connectAndSendThread != null) {
            connectAndSendThread.interrupt();
            connectAndSendThread = null;
        }
        if (readerThread != null) {
            readerThread.interrupt();
            readerThread = null;
        }
    }

    private void runTransportSession(@NonNull StreamingConfig config, @NonNull Listener listener) {
        try {
            ParsedRtmpUrl endpoint = parseRtmpUrl(config.getRtmpUrl(), config.getStreamKey());
            if (endpoint == null) {
                listener.onTransportError("Invalid RTMP/RTMPS URL format.", false);
                return;
            }
            if (endpoint.streamKey.isEmpty()) {
                listener.onTransportError("Stream key is required before starting live broadcast.", false);
                return;
            }

            listener.onConnecting(endpoint.scheme + "://" + endpoint.host + ":" + endpoint.port + "/" + endpoint.app);

            openSocket(endpoint);
            performHandshake();

            readerThread = new Thread(() -> readServerLoop(listener), "SMR-RtmpReader");
            readerThread.start();

            // Send larger chunk size & window acknowledgement size
            sendSetChunkSize(OUTBOUND_CHUNK_SIZE);
            sendWindowAckSize(2_500_000);

            // Step 1: RTMP connect
            listener.onStartingStream();
            sendConnectCommand(endpoint.app, endpoint.tcUrl);
            waitForConnectResponse();
            if (!connectSucceeded) {
                throw new IOException(lastServerError != null ? lastServerError : "RTMP connect rejected by server.");
            }

            // Step 2: releaseStream + FCPublish + createStream
            writeCommandPacket(CSID_COMMAND, 0, "releaseStream", 2.0, endpoint.streamKey);
            writeCommandPacket(CSID_COMMAND, 0, "FCPublish", 3.0, endpoint.streamKey);
            writeCommandPacket(CSID_COMMAND, 0, "createStream", 4.0);
            outStream.flush();

            int assignedStreamId = waitForCreateStreamId();
            this.publishStreamId = assignedStreamId;

            // Step 3: publish
            writePublishCommand(assignedStreamId, endpoint.streamKey);
            outStream.flush();

            // Wait for server NetStream.Publish.Start confirmation BEFORE emitting LIVE status
            waitForPublishConfirmation();
            if (!publishConfirmed.get()) {
                throw new IOException(lastServerError != null ? lastServerError : "Server did not confirm live publish.");
            }

            // Send metadata + any already-cached A/V sequence headers
            sendOnMetaData(config, assignedStreamId);
            if (cachedSps != null && cachedPps != null) {
                enqueueVideoSequenceHeader(cachedSps, cachedPps);
            }
            if (cachedAsc != null) {
                enqueueAudioSequenceHeader(cachedAsc);
            }

            listener.onLiveConfirmed();
            drainOutboundLoop(listener);
        } catch (Exception e) {
            if (running.get()) {
                Log.w(TAG, "RTMP transport session error: " + e.getMessage());
                running.set(false);
                publishConfirmed.set(false);
                closeSocketQuietly();
                listener.onTransportError(
                        e.getMessage() != null ? e.getMessage() : "Live streaming connection lost.",
                        true);
            }
        }
    }

    private void openSocket(@NonNull ParsedRtmpUrl endpoint) throws IOException {
        if (endpoint.tls) {
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket sslSocket = (SSLSocket) factory.createSocket();
            sslSocket.connect(new InetSocketAddress(endpoint.host, endpoint.port), CONNECT_TIMEOUT_MS);
            sslSocket.setTcpNoDelay(true);
            sslSocket.setSoTimeout(SOCKET_READ_TIMEOUT_MS);
            sslSocket.startHandshake();
            this.socket = sslSocket;
        } else {
            Socket plainSocket = new Socket();
            plainSocket.connect(new InetSocketAddress(endpoint.host, endpoint.port), CONNECT_TIMEOUT_MS);
            plainSocket.setTcpNoDelay(true);
            plainSocket.setSoTimeout(SOCKET_READ_TIMEOUT_MS);
            this.socket = plainSocket;
        }
        this.inStream = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 16384));
        this.outStream = new BufferedOutputStream(socket.getOutputStream(), 16384);
    }

    private void performHandshake() throws IOException {
        if (outStream == null || inStream == null) {
            throw new IOException("Socket streams not open");
        }
        byte[] c0c1 = new byte[1 + RTMP_HANDSHAKE_SIZE];
        c0c1[0] = 0x03;
        new SecureRandom().nextBytes(c0c1);
        c0c1[0] = 0x03;
        // C1 timestamp = 0, zero = 0
        for (int i = 1; i <= 8; i++) {
            c0c1[i] = 0;
        }
        outStream.write(c0c1);
        outStream.flush();

        byte s0 = inStream.readByte();
        if (s0 != 0x03) {
            throw new IOException("Unsupported RTMP server version: " + s0);
        }
        byte[] s1 = new byte[RTMP_HANDSHAKE_SIZE];
        inStream.readFully(s1);
        byte[] s2 = new byte[RTMP_HANDSHAKE_SIZE];
        inStream.readFully(s2);

        // Send C2 (echo S1)
        outStream.write(s1);
        outStream.flush();
    }

    private void drainOutboundLoop(@NonNull Listener listener) throws IOException {
        long lastMetricTimeMs = System.currentTimeMillis();
        while (running.get() && outStream != null) {
            QueuedPacket packet;
            try {
                packet = outboundQueue.poll(200, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                break;
            }
            if (packet != null) {
                writeChunkedMessage(packet.csid, packet.msgTypeId, packet.msgStreamId, packet.timestampMs, packet.payload);
                bytesSentInWindow.addAndGet(packet.payload.length);
                if (!packet.isConfig) {
                    if (packet.isVideo) {
                        videoFramesSent.incrementAndGet();
                    } else {
                        audioFramesSent.incrementAndGet();
                    }
                }
                if (outboundQueue.isEmpty()) {
                    outStream.flush();
                }
            }
            long now = System.currentTimeMillis();
            long elapsed = now - lastMetricTimeMs;
            if (elapsed >= 1000L) {
                long bytes = bytesSentInWindow.getAndSet(0);
                int kbps = (int) ((bytes * 8L) / Math.max(1L, elapsed));
                listener.onUploadMetrics(kbps, droppedFrames.get(), videoFramesSent.get(), audioFramesSent.get());
                lastMetricTimeMs = now;
            }
        }
    }

    private void enqueueMediaPacket(@NonNull QueuedPacket packet) {
        if (!outboundQueue.offer(packet)) {
            // Drop oldest non-key/non-config frame cleanly
            QueuedPacket dropped = outboundQueue.poll();
            if (dropped != null && dropped.isConfig) {
                // Restore config if we accidentally polled a config packet
                outboundQueue.offer(dropped);
                droppedFrames.incrementAndGet();
                return;
            }
            droppedFrames.incrementAndGet();
            outboundQueue.offer(packet);
        }
    }

    private void enqueueVideoSequenceHeader(@NonNull byte[] sps, @NonNull byte[] pps) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(16 + sps.length + pps.length);
        // FLV Video Tag header: Keyframe (1) + AVC (7), AVCPacketType = 0 (seq header), CTS = 0
        baos.write(0x17);
        baos.write(0x00);
        baos.write(0x00);
        baos.write(0x00);
        baos.write(0x00);

        // AVCDecoderConfigurationRecord
        baos.write(0x01);
        baos.write(sps.length > 1 ? sps[1] : 0x42);
        baos.write(sps.length > 2 ? sps[2] : 0xC0);
        baos.write(sps.length > 3 ? sps[3] : 0x1F);
        baos.write(0xFF); // 4-byte NALU lengthSizeMinusOne = 3
        baos.write(0xE1); // 1 SPS
        baos.write((sps.length >> 8) & 0xFF);
        baos.write(sps.length & 0xFF);
        baos.write(sps, 0, sps.length);
        baos.write(0x01); // 1 PPS
        baos.write((pps.length >> 8) & 0xFF);
        baos.write(pps.length & 0xFF);
        baos.write(pps, 0, pps.length);

        sentVideoSeqHeader = true;
        enqueueMediaPacket(new QueuedPacket(
                CSID_VIDEO, MSG_VIDEO, publishStreamId, 0L, baos.toByteArray(), true, true, true));
    }

    private void enqueueAudioSequenceHeader(@NonNull byte[] asc) {
        byte[] payload = new byte[2 + asc.length];
        payload[0] = (byte) 0xAF; // AAC 44kHz 16bit stereo
        payload[1] = 0x00;        // AAC sequence header
        System.arraycopy(asc, 0, payload, 2, asc.length);
        sentAudioSeqHeader = true;
        enqueueMediaPacket(new QueuedPacket(
                CSID_AUDIO, MSG_AUDIO, publishStreamId, 0L, payload, false, false, true));
    }

    @Nullable
    private byte[] buildAvcVideoTag(@NonNull byte[] annexB, boolean isKeyFrame) {
        List<byte[]> nalus = splitAnnexBNalus(annexB);
        if (nalus.isEmpty()) {
            return null;
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream(annexB.length + 16);
        baos.write(isKeyFrame ? 0x17 : 0x27);
        baos.write(0x01); // AVC NALU
        baos.write(0x00);
        baos.write(0x00);
        baos.write(0x00);

        for (byte[] nalu : nalus) {
            if (nalu.length == 0) continue;
            int type = nalu[0] & 0x1F;
            if (type == 7 || type == 8) {
                continue; // SPS/PPS already sent via sequence header
            }
            baos.write((nalu.length >> 24) & 0xFF);
            baos.write((nalu.length >> 16) & 0xFF);
            baos.write((nalu.length >> 8) & 0xFF);
            baos.write(nalu.length & 0xFF);
            baos.write(nalu, 0, nalu.length);
        }
        byte[] result = baos.toByteArray();
        return result.length > 5 ? result : null;
    }

    @NonNull
    private List<byte[]> splitAnnexBNalus(@NonNull byte[] data) {
        List<byte[]> out = new ArrayList<>();
        int i = 0;
        int start = -1;
        while (i <= data.length - 3) {
            boolean is4 = (i <= data.length - 4 && data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 0 && data[i + 3] == 1);
            boolean is3 = (data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 1);
            if (is4 || is3) {
                if (start >= 0 && i > start) {
                    byte[] nalu = new byte[i - start];
                    System.arraycopy(data, start, nalu, 0, nalu.length);
                    out.add(nalu);
                }
                start = i + (is4 ? 4 : 3);
                i = start;
            } else {
                i++;
            }
        }
        if (start >= 0 && start < data.length) {
            byte[] nalu = new byte[data.length - start];
            System.arraycopy(data, start, nalu, 0, nalu.length);
            out.add(nalu);
        } else if (start == -1 && data.length > 0) {
            out.add(data);
        }
        return out;
    }

    @NonNull
    private byte[] stripAdtsHeaderIfPresent(@NonNull byte[] raw) {
        if (raw.length > 7 && (raw[0] & 0xFF) == 0xFF && (raw[1] & 0xF0) == 0xF0) {
            byte[] stripped = new byte[raw.length - 7];
            System.arraycopy(raw, 7, stripped, 0, stripped.length);
            return stripped;
        }
        return raw;
    }

    // ==================== RTMP Chunk & AMF0 Serialization ====================

    private void sendSetChunkSize(int size) throws IOException {
        byte[] payload = new byte[]{
                (byte) ((size >> 24) & 0x7F),
                (byte) ((size >> 16) & 0xFF),
                (byte) ((size >> 8) & 0xFF),
                (byte) (size & 0xFF)
        };
        writeChunkedMessage(CSID_PROTOCOL, MSG_SET_CHUNK_SIZE, 0, 0, payload);
        if (outStream != null) outStream.flush();
    }

    private void sendWindowAckSize(int windowSize) throws IOException {
        byte[] payload = ByteBuffer.allocate(4).putInt(windowSize).array();
        writeChunkedMessage(CSID_PROTOCOL, MSG_WINDOW_ACK_SIZE, 0, 0, payload);
        if (outStream != null) outStream.flush();
    }

    private void sendPingResponse(int timestamp) throws IOException {
        byte[] payload = new byte[6];
        payload[0] = 0x00;
        payload[1] = 0x07; // PingResponse event type 7
        payload[2] = (byte) ((timestamp >> 24) & 0xFF);
        payload[3] = (byte) ((timestamp >> 16) & 0xFF);
        payload[4] = (byte) ((timestamp >> 8) & 0xFF);
        payload[5] = (byte) (timestamp & 0xFF);
        writeChunkedMessage(CSID_PROTOCOL, MSG_USER_CONTROL, 0, 0, payload);
        if (outStream != null) outStream.flush();
    }

    private void sendConnectCommand(@NonNull String app, @NonNull String tcUrl) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(256);
        writeAmfString(baos, "connect");
        writeAmfNumber(baos, 1.0);
        // Connect properties object
        baos.write(0x03);
        writeAmfObjectProperty(baos, "app", app);
        writeAmfObjectProperty(baos, "flashVer", "FMLE/3.0 (compatible; SocialMediaRecorder)");
        writeAmfObjectProperty(baos, "tcUrl", tcUrl);
        writeAmfObjectNumberProperty(baos, "audioCodecs", 1024.0); // AAC
        writeAmfObjectNumberProperty(baos, "videoCodecs", 128.0);  // H264
        writeAmfObjectNumberProperty(baos, "videoFunction", 1.0);
        baos.write(0x00);
        baos.write(0x00);
        baos.write(0x09); // End of object
        writeChunkedMessage(CSID_COMMAND, MSG_COMMAND_AMF0, 0, 0, baos.toByteArray());
        if (outStream != null) outStream.flush();
    }

    private void writePublishCommand(int streamId, @NonNull String streamKey) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        writeAmfString(baos, "publish");
        writeAmfNumber(baos, 5.0);
        baos.write(0x05); // AMF0 null
        writeAmfString(baos, streamKey);
        writeAmfString(baos, "live");
        writeChunkedMessage(CSID_COMMAND, MSG_COMMAND_AMF0, streamId, 0, baos.toByteArray());
    }

    private void writeCommandPacket(int csid, int streamId, @NonNull String command, double transId, @NonNull Object... args)
            throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        writeAmfString(baos, command);
        writeAmfNumber(baos, transId);
        baos.write(0x05); // command object null
        for (Object arg : args) {
            if (arg instanceof String) {
                writeAmfString(baos, (String) arg);
            } else if (arg instanceof Number) {
                writeAmfNumber(baos, ((Number) arg).doubleValue());
            } else {
                baos.write(0x05);
            }
        }
        writeChunkedMessage(csid, MSG_COMMAND_AMF0, streamId, 0, baos.toByteArray());
    }

    private void sendOnMetaData(@NonNull StreamingConfig config, int streamId) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(256);
        writeAmfString(baos, "@setDataFrame");
        writeAmfString(baos, "onMetaData");
        // ECMA Array (0x08)
        baos.write(0x08);
        baos.write(0x00);
        baos.write(0x00);
        baos.write(0x00);
        baos.write(0x0A); // 10 entries
        writeAmfObjectNumberProperty(baos, "width", config.getWidth());
        writeAmfObjectNumberProperty(baos, "height", config.getHeight());
        writeAmfObjectNumberProperty(baos, "videodatarate", config.getVideoBitrateBps() / 1000.0);
        writeAmfObjectNumberProperty(baos, "framerate", config.getFps());
        writeAmfObjectNumberProperty(baos, "videocodecid", 7.0); // H.264 / AVC
        writeAmfObjectNumberProperty(baos, "audiodatarate", config.getAudioBitrateBps() / 1000.0);
        writeAmfObjectNumberProperty(baos, "audiosamplerate", config.getAudioSampleRateHz());
        writeAmfObjectNumberProperty(baos, "audiosamplesize", 16.0);
        writeAmfObjectBoolProperty(baos, "stereo", true);
        writeAmfObjectNumberProperty(baos, "audiocodecid", 10.0); // AAC
        baos.write(0x00);
        baos.write(0x00);
        baos.write(0x09);
        writeChunkedMessage(CSID_COMMAND, MSG_DATA_AMF0, streamId, 0, baos.toByteArray());
    }

    private synchronized void writeChunkedMessage(int csid, int msgTypeId, int msgStreamId, long timestampMs, @NonNull byte[] payload)
            throws IOException {
        if (outStream == null) {
            throw new IOException("Output stream closed");
        }
        int offset = 0;
        int len = payload.length;
        boolean firstChunk = true;
        int ts = (int) Math.min(timestampMs, 0xFFFFFFL);
        boolean extendedTs = timestampMs >= 0xFFFFFFL;

        while (offset < len || (len == 0 && firstChunk)) {
            int chunkPayloadLen = Math.min(OUTBOUND_CHUNK_SIZE, len - offset);
            if (firstChunk) {
                // Chunk basic header fmt=0 (11-byte message header)
                outStream.write(csid & 0x3F);
                int headerTs = extendedTs ? 0xFFFFFF : ts;
                outStream.write((headerTs >> 16) & 0xFF);
                outStream.write((headerTs >> 8) & 0xFF);
                outStream.write(headerTs & 0xFF);

                outStream.write((len >> 16) & 0xFF);
                outStream.write((len >> 8) & 0xFF);
                outStream.write(len & 0xFF);

                outStream.write(msgTypeId & 0xFF);

                // message stream id is little-endian
                outStream.write(msgStreamId & 0xFF);
                outStream.write((msgStreamId >> 8) & 0xFF);
                outStream.write((msgStreamId >> 16) & 0xFF);
                outStream.write((msgStreamId >> 24) & 0xFF);

                if (extendedTs) {
                    int ext = (int) timestampMs;
                    outStream.write((ext >> 24) & 0xFF);
                    outStream.write((ext >> 16) & 0xFF);
                    outStream.write((ext >> 8) & 0xFF);
                    outStream.write(ext & 0xFF);
                }
                firstChunk = false;
            } else {
                // Chunk basic header fmt=3 (continuation)
                outStream.write(0xC0 | (csid & 0x3F));
                if (extendedTs) {
                    int ext = (int) timestampMs;
                    outStream.write((ext >> 24) & 0xFF);
                    outStream.write((ext >> 16) & 0xFF);
                    outStream.write((ext >> 8) & 0xFF);
                    outStream.write(ext & 0xFF);
                }
            }
            if (chunkPayloadLen > 0) {
                outStream.write(payload, offset, chunkPayloadLen);
                offset += chunkPayloadLen;
            }
            if (len == 0) {
                break;
            }
        }
    }

    // ==================== Inbound Chunk Reader & AMF0 Parser ====================

    private void readServerLoop(@NonNull Listener listener) {
        Map<Integer, ChunkAssembly> assemblies = new HashMap<>();
        try {
            while (running.get() && inStream != null) {
                int basicHeader = inStream.readUnsignedByte();
                int fmt = (basicHeader >> 6) & 0x03;
                int csid = basicHeader & 0x3F;
                if (csid == 0) {
                    csid = 64 + inStream.readUnsignedByte();
                } else if (csid == 1) {
                    int b1 = inStream.readUnsignedByte();
                    int b2 = inStream.readUnsignedByte();
                    csid = 64 + b1 + b2 * 256;
                }

                ChunkAssembly asm = assemblies.get(csid);
                if (asm == null) {
                    asm = new ChunkAssembly();
                    asm.csid = csid;
                    assemblies.put(csid, asm);
                }

                if (fmt == 0) {
                    int ts = readUint24();
                    asm.messageLength = readUint24();
                    asm.messageTypeId = inStream.readUnsignedByte();
                    asm.messageStreamId = readIntLE();
                    if (ts == 0xFFFFFF) ts = inStream.readInt();
                    asm.timestamp = ts;
                } else if (fmt == 1) {
                    int tsDelta = readUint24();
                    asm.messageLength = readUint24();
                    asm.messageTypeId = inStream.readUnsignedByte();
                    if (tsDelta == 0xFFFFFF) tsDelta = inStream.readInt();
                    asm.timestampDelta = tsDelta;
                    asm.timestamp += tsDelta;
                } else if (fmt == 2) {
                    int tsDelta = readUint24();
                    if (tsDelta == 0xFFFFFF) tsDelta = inStream.readInt();
                    asm.timestampDelta = tsDelta;
                    asm.timestamp += tsDelta;
                }

                if (asm.buffer == null || asm.bytesRemaining <= 0) {
                    asm.buffer = new ByteArrayOutputStream(Math.max(64, asm.messageLength));
                    asm.bytesRemaining = asm.messageLength;
                }

                int toRead = Math.min(inboundChunkSize, asm.bytesRemaining);
                byte[] chunkBytes = new byte[toRead];
                inStream.readFully(chunkBytes);
                asm.buffer.write(chunkBytes);
                asm.bytesRemaining -= toRead;

                if (asm.bytesRemaining <= 0) {
                    byte[] fullMessage = asm.buffer.toByteArray();
                    asm.buffer = null;
                    handleServerMessage(asm.messageTypeId, fullMessage, listener);
                }
            }
        } catch (EOFException eof) {
            if (running.get()) {
                notifyCommandFailure("Remote RTMP server closed connection.");
                running.set(false);
                publishConfirmed.set(false);
                listener.onTransportDisconnected("Server closed connection", true);
            }
        } catch (Exception e) {
            if (running.get()) {
                notifyCommandFailure("RTMP connection interrupted: " + e.getMessage());
                running.set(false);
                publishConfirmed.set(false);
                listener.onTransportDisconnected("Connection lost: " + e.getMessage(), true);
            }
        }
    }

    private void handleServerMessage(int msgTypeId, @NonNull byte[] payload, @NonNull Listener listener) {
        if (msgTypeId == MSG_SET_CHUNK_SIZE && payload.length >= 4) {
            inboundChunkSize = ByteBuffer.wrap(payload).getInt() & 0x7FFFFFFF;
            if (inboundChunkSize <= 0) inboundChunkSize = DEFAULT_INBOUND_CHUNK_SIZE;
        } else if (msgTypeId == MSG_USER_CONTROL && payload.length >= 6) {
            int eventType = ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF);
            if (eventType == 6) {
                int pingTs = ByteBuffer.wrap(payload, 2, 4).getInt();
                try {
                    sendPingResponse(pingTs);
                } catch (IOException ignored) {
                }
            }
        } else if (msgTypeId == MSG_COMMAND_AMF0) {
            handleAmf0Command(payload, listener);
        }
    }

    private void handleAmf0Command(@NonNull byte[] payload, @NonNull Listener listener) {
        List<Object> values = decodeAmf0List(payload);
        if (values.isEmpty()) return;
        String cmd = String.valueOf(values.get(0));
        double transId = values.size() > 1 && values.get(1) instanceof Number
                ? ((Number) values.get(1)).doubleValue() : -1;

        if ("_result".equals(cmd)) {
            synchronized (commandLock) {
                if (transId == 1.0) {
                    connectSucceeded = true;
                    connectResultReceived = true;
                } else if (transId == 4.0 && values.size() > 3 && values.get(3) instanceof Number) {
                    pendingCreateStreamResult = ((Number) values.get(3)).doubleValue();
                }
                commandLock.notifyAll();
            }
        } else if ("_error".equals(cmd)) {
            String desc = extractStatusDescription(values);
            synchronized (commandLock) {
                lastServerError = desc != null ? desc : "RTMP server rejected command.";
                connectSucceeded = false;
                connectResultReceived = true;
                commandLock.notifyAll();
            }
        } else if ("onStatus".equals(cmd)) {
            String code = extractStatusCode(values);
            String desc = extractStatusDescription(values);
            synchronized (commandLock) {
                if ("NetStream.Publish.Start".equals(code)) {
                    publishConfirmed.set(true);
                    commandLock.notifyAll();
                } else if (code != null && (code.contains("Failed") || code.contains("BadName") || code.contains("Rejected"))) {
                    lastServerError = desc != null ? desc : ("Publish error: " + code);
                    publishConfirmed.set(false);
                    commandLock.notifyAll();
                } else if ("NetStream.Unpublish.Success".equals(code)) {
                    running.set(false);
                    publishConfirmed.set(false);
                    listener.onTransportDisconnected("Stream unpublished by server", false);
                }
            }
        }
    }

    private void waitForConnectResponse() throws IOException, InterruptedException {
        long deadline = System.currentTimeMillis() + 8000L;
        synchronized (commandLock) {
            while (!connectResultReceived && running.get()) {
                long rem = deadline - System.currentTimeMillis();
                if (rem <= 0) {
                    throw new IOException("Timed out waiting for RTMP connect confirmation.");
                }
                commandLock.wait(rem);
            }
        }
    }

    private int waitForCreateStreamId() throws IOException, InterruptedException {
        long deadline = System.currentTimeMillis() + 8000L;
        synchronized (commandLock) {
            while (pendingCreateStreamResult == null && lastServerError == null && running.get()) {
                long rem = deadline - System.currentTimeMillis();
                if (rem <= 0) {
                    throw new IOException("Timed out waiting for RTMP createStream response.");
                }
                commandLock.wait(rem);
            }
            if (lastServerError != null) {
                throw new IOException(lastServerError);
            }
            return pendingCreateStreamResult != null ? pendingCreateStreamResult.intValue() : 1;
        }
    }

    private void waitForPublishConfirmation() throws IOException, InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000L;
        synchronized (commandLock) {
            while (!publishConfirmed.get() && lastServerError == null && running.get()) {
                long rem = deadline - System.currentTimeMillis();
                if (rem <= 0) {
                    throw new IOException("Timed out waiting for server NetStream.Publish.Start confirmation.");
                }
                commandLock.wait(rem);
            }
            if (lastServerError != null) {
                throw new IOException(lastServerError);
            }
        }
    }

    private void notifyCommandFailure(@NonNull String message) {
        synchronized (commandLock) {
            if (lastServerError == null) {
                lastServerError = message;
            }
            connectResultReceived = true;
            commandLock.notifyAll();
        }
    }

    private void closeSocketQuietly() {
        if (socket != null) {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
            socket = null;
        }
        inStream = null;
        outStream = null;
    }

    // ==================== Minimal AMF0 Helpers ====================

    private void writeAmfString(@NonNull ByteArrayOutputStream out, @NonNull String value) throws IOException {
        byte[] utf8 = value.getBytes(StandardCharsets.UTF_8);
        out.write(0x02);
        out.write((utf8.length >> 8) & 0xFF);
        out.write(utf8.length & 0xFF);
        out.write(utf8);
    }

    private void writeAmfNumber(@NonNull ByteArrayOutputStream out, double value) {
        long bits = Double.doubleToRawLongBits(value);
        out.write(0x00);
        for (int shift = 56; shift >= 0; shift -= 8) {
            out.write((int) ((bits >> shift) & 0xFF));
        }
    }

    private void writeAmfObjectKey(@NonNull ByteArrayOutputStream out, @NonNull String key) throws IOException {
        byte[] utf8 = key.getBytes(StandardCharsets.UTF_8);
        out.write((utf8.length >> 8) & 0xFF);
        out.write(utf8.length & 0xFF);
        out.write(utf8);
    }

    private void writeAmfObjectProperty(@NonNull ByteArrayOutputStream out, @NonNull String key, @NonNull String val) throws IOException {
        writeAmfObjectKey(out, key);
        writeAmfString(out, val);
    }

    private void writeAmfObjectNumberProperty(@NonNull ByteArrayOutputStream out, @NonNull String key, double val) throws IOException {
        writeAmfObjectKey(out, key);
        writeAmfNumber(out, val);
    }

    private void writeAmfObjectBoolProperty(@NonNull ByteArrayOutputStream out, @NonNull String key, boolean val) throws IOException {
        writeAmfObjectKey(out, key);
        out.write(0x01);
        out.write(val ? 0x01 : 0x00);
    }

    private List<Object> decodeAmf0List(@NonNull byte[] bytes) {
        List<Object> items = new ArrayList<>();
        ByteBuffer buf = ByteBuffer.wrap(bytes);
        while (buf.hasRemaining()) {
            Object obj = decodeAmf0Value(buf);
            if (obj != null) items.add(obj);
        }
        return items;
    }

    @Nullable
    private Object decodeAmf0Value(@NonNull ByteBuffer buf) {
        if (!buf.hasRemaining()) return null;
        int marker = buf.get() & 0xFF;
        switch (marker) {
            case 0x00: // Number
                return buf.remaining() >= 8 ? buf.getDouble() : null;
            case 0x01: // Boolean
                return buf.hasRemaining() ? (buf.get() != 0) : null;
            case 0x02: { // String
                if (buf.remaining() < 2) return null;
                int len = buf.getShort() & 0xFFFF;
                if (buf.remaining() < len) return null;
                byte[] str = new byte[len];
                buf.get(str);
                return new String(str, StandardCharsets.UTF_8);
            }
            case 0x03: { // Object
                Map<String, Object> map = new HashMap<>();
                while (buf.remaining() >= 3) {
                    int keyLen = buf.getShort() & 0xFFFF;
                    if (keyLen == 0 && buf.hasRemaining() && (buf.get() & 0xFF) == 0x09) {
                        break;
                    }
                    if (buf.remaining() < keyLen) break;
                    byte[] kBytes = new byte[keyLen];
                    buf.get(kBytes);
                    String key = new String(kBytes, StandardCharsets.UTF_8);
                    Object val = decodeAmf0Value(buf);
                    map.put(key, val);
                }
                return map;
            }
            case 0x05: // Null
            case 0x06: // Undefined
                return null;
            case 0x08: { // ECMA array
                if (buf.remaining() < 4) return null;
                buf.getInt();
                Map<String, Object> map = new HashMap<>();
                while (buf.remaining() >= 3) {
                    int keyLen = buf.getShort() & 0xFFFF;
                    if (keyLen == 0 && buf.hasRemaining() && (buf.get() & 0xFF) == 0x09) {
                        break;
                    }
                    if (buf.remaining() < keyLen) break;
                    byte[] kBytes = new byte[keyLen];
                    buf.get(kBytes);
                    map.put(new String(kBytes, StandardCharsets.UTF_8), decodeAmf0Value(buf));
                }
                return map;
            }
            default:
                buf.position(buf.limit());
                return null;
        }
    }

    @Nullable
    private String extractStatusCode(@NonNull List<Object> values) {
        for (Object obj : values) {
            if (obj instanceof Map) {
                Object code = ((Map<?, ?>) obj).get("code");
                if (code != null) return String.valueOf(code);
            }
        }
        return null;
    }

    @Nullable
    private String extractStatusDescription(@NonNull List<Object> values) {
        for (Object obj : values) {
            if (obj instanceof Map) {
                Object desc = ((Map<?, ?>) obj).get("description");
                if (desc != null) return String.valueOf(desc);
            }
        }
        return null;
    }

    private int readUint24() throws IOException {
        if (inStream == null) throw new EOFException();
        int b1 = inStream.readUnsignedByte();
        int b2 = inStream.readUnsignedByte();
        int b3 = inStream.readUnsignedByte();
        return (b1 << 16) | (b2 << 8) | b3;
    }

    private int readIntLE() throws IOException {
        if (inStream == null) throw new EOFException();
        int b1 = inStream.readUnsignedByte();
        int b2 = inStream.readUnsignedByte();
        int b3 = inStream.readUnsignedByte();
        int b4 = inStream.readUnsignedByte();
        return b1 | (b2 << 8) | (b3 << 16) | (b4 << 24);
    }

    private static final class ParsedRtmpUrl {
        final String scheme;
        final boolean tls;
        final String host;
        final int port;
        final String app;
        final String tcUrl;
        final String streamKey;

        ParsedRtmpUrl(String scheme, boolean tls, String host, int port, String app, String tcUrl, String streamKey) {
            this.scheme = scheme;
            this.tls = tls;
            this.host = host;
            this.port = port;
            this.app = app;
            this.tcUrl = tcUrl;
            this.streamKey = streamKey;
        }
    }

    @Nullable
    private ParsedRtmpUrl parseRtmpUrl(@NonNull String rawUrl, @NonNull String explicitStreamKey) {
        try {
            URI uri = URI.create(rawUrl.trim());
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase() : "";
            boolean tls = "rtmps".equals(scheme);
            if (!tls && !"rtmp".equals(scheme)) {
                return null;
            }
            String host = uri.getHost();
            if (host == null || host.isEmpty()) {
                return null;
            }
            int port = uri.getPort();
            if (port <= 0) {
                port = tls ? 443 : 1935;
            }
            String path = uri.getRawPath();
            if (path == null) path = "";
            while (path.startsWith("/")) path = path.substring(1);
            while (path.endsWith("/")) path = path.substring(0, path.length() - 1);

            String app = path;
            String key = explicitStreamKey.trim();
            if (key.isEmpty() && path.contains("/")) {
                int lastSlash = path.lastIndexOf('/');
                app = path.substring(0, lastSlash);
                key = path.substring(lastSlash + 1);
            }
            if (app.isEmpty()) {
                app = "live";
            }
            String tcUrl = scheme + "://" + host + ":" + port + "/" + app;
            return new ParsedRtmpUrl(scheme, tls, host, port, app, tcUrl, key);
        } catch (Exception e) {
            return null;
        }
    }
}
