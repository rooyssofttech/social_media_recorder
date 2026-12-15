package com.example.screenrecorder.recorder;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.util.Log;

import com.example.screenrecorder.social.SocialAccount;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLSocketFactory;

/**
 * Pure-Java RTMP / RTMPS live streamer that tees encoded H.264 + AAC frames
 * from {@link MediaMuxerWrapper} to Facebook, YouTube, or Twitter/X.
 */
public class RtmpLiveStreamer {

    private static final String TAG = "RtmpLiveStreamer";
    private static final int CHUNK_SIZE = 4096;
    private static final int MAX_QUEUE_SIZE = 120;

    public interface LiveStreamListener {
        void onConnecting(SocialAccount account);
        void onLiveStarted(SocialAccount account);
        void onLiveStopped();
        void onLiveError(String message);
    }

    private static class FramePacket {
        final boolean isVideo;
        final boolean isKeyframe;
        final long timestampMs;
        final byte[] data;

        FramePacket(boolean isVideo, boolean isKeyframe, long timestampMs, byte[] data) {
            this.isVideo = isVideo;
            this.isKeyframe = isKeyframe;
            this.timestampMs = timestampMs;
            this.data = data;
        }
    }

    private final SocialAccount account;
    private final LiveStreamListener listener;
    private final LinkedBlockingQueue<FramePacket> queue = new LinkedBlockingQueue<>(MAX_QUEUE_SIZE);

    private volatile boolean running = false;
    private volatile boolean connected = false;
    private Thread workerThread;
    private Socket socket;

    private MediaFormat videoFormat;
    private MediaFormat audioFormat;
    private boolean videoConfigSent = false;
    private boolean audioConfigSent = false;
    private boolean metaDataSent = false;
    private int publishedStreamId = 1;
    private long baseTimestampUs = -1L;

    public RtmpLiveStreamer(SocialAccount account, LiveStreamListener listener) {
        this.account = account;
        this.listener = listener;
    }

    public synchronized void setFormats(MediaFormat videoFormat, MediaFormat audioFormat) {
        this.videoFormat = videoFormat;
        this.audioFormat = audioFormat;
    }

    public void start() {
        if (running) {
            return;
        }
        running = true;
        workerThread = new Thread(this::runLoop, "RtmpLiveThread");
        workerThread.start();
    }

    public void stop() {
        running = false;
        if (workerThread != null) {
            workerThread.interrupt();
        }
        closeSocketQuietly();
    }

    public boolean isConnected() {
        return connected;
    }

    public void enqueueSample(boolean isVideo, ByteBuffer buffer, MediaCodec.BufferInfo info) {
        if (!running || !connected || info.size <= 0) {
            return;
        }
        if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
            return;
        }
        if (baseTimestampUs < 0) {
            baseTimestampUs = info.presentationTimeUs;
        }
        long tsMs = Math.max(0L, (info.presentationTimeUs - baseTimestampUs) / 1000L);
        byte[] bytes = new byte[info.size];
        ByteBuffer dup = buffer.duplicate();
        dup.position(info.offset);
        dup.limit(info.offset + info.size);
        dup.get(bytes);

        boolean keyframe = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
        FramePacket packet = new FramePacket(isVideo, keyframe, tsMs, bytes);
        if (!queue.offer(packet)) {
            // Drop oldest packet if network is congested to keep local recording unaffected
            queue.poll();
            queue.offer(packet);
        }
    }

    private void runLoop() {
        try {
            if (listener != null) {
                listener.onConnecting(account);
            }
            connectAndPublish();
            connected = true;
            if (listener != null) {
                listener.onLiveStarted(account);
            }

            OutputStream out = socket.getOutputStream();
            while (running) {
                if (!metaDataSent && videoFormat != null) {
                    sendMetaData(out, videoFormat, audioFormat);
                    metaDataSent = true;
                }
                if (!videoConfigSent && videoFormat != null) {
                    sendVideoSequenceHeader(out, videoFormat);
                    videoConfigSent = true;
                }
                if (!audioConfigSent && audioFormat != null) {
                    sendAudioSequenceHeader(out, audioFormat);
                    audioConfigSent = true;
                }

                FramePacket pkt = queue.poll(100, TimeUnit.MILLISECONDS);
                if (pkt == null) {
                    continue;
                }
                if (pkt.isVideo) {
                    sendVideoFrame(out, pkt);
                } else {
                    sendAudioFrame(out, pkt);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            Log.e(TAG, "RTMP stream error", e);
            if (running && listener != null) {
                String msg = e.getMessage() != null ? e.getMessage() : "Connection failed";
                listener.onLiveError(msg);
            }
        } finally {
            connected = false;
            running = false;
            closeSocketQuietly();
            if (listener != null) {
                listener.onLiveStopped();
            }
        }
    }

    private void connectAndPublish() throws Exception {
        String rawUrl = account.rtmpUrl != null ? account.rtmpUrl.trim() : "";
        URI uri = URI.create(rawUrl);
        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase() : "rtmp";
        boolean useTls = "rtmps".equals(scheme);
        String host = uri.getHost();
        if (host == null || host.isEmpty()) {
            throw new IOException("Invalid RTMP host: " + rawUrl);
        }
        int port = uri.getPort();
        if (port <= 0) {
            port = useTls ? 443 : 1935;
        }
        String path = uri.getPath() != null ? uri.getPath() : "";
        String app = path.replaceAll("^/+|/+$", "");
        if (app.isEmpty()) {
            app = "live2";
        }
        String streamKey = account.streamKey != null ? account.streamKey.trim() : "";
        if (streamKey.isEmpty()) {
            throw new IOException("Stream key is empty");
        }

        Socket rawSocket = new Socket();
        rawSocket.connect(new InetSocketAddress(host, port), 10_000);
        rawSocket.setSoTimeout(10_000);
        if (useTls) {
            socket = ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(rawSocket, host, port, true);
        } else {
            socket = rawSocket;
        }

        InputStream in = new BufferedInputStream(socket.getInputStream());
        OutputStream out = socket.getOutputStream();

        performHandshake(in, out);

        // Set chunk size (4096)
        ByteArrayOutputStream cs = new ByteArrayOutputStream();
        DataOutputStream csd = new DataOutputStream(cs);
        csd.writeInt(CHUNK_SIZE);
        sendRtmpPacket(out, 2, 0, 0x01, 0, cs.toByteArray());

        // connect (FMLE-compatible properties required by Facebook & YouTube RTMP ingests)
        String tcUrl = scheme + "://" + host + ((port != 1935 && port != 443) ? ":" + port : "") + "/" + app;
        ByteArrayOutputStream connectBody = new ByteArrayOutputStream();
        writeAmfString(connectBody, "connect");
        writeAmfNumber(connectBody, 1.0);
        connectBody.write(0x03); // Object
        writeAmfObjectProperty(connectBody, "app", app);
        writeAmfObjectProperty(connectBody, "flashVer", "FMLE/3.0 (compatible; FMSc/1.0)");
        writeAmfObjectProperty(connectBody, "tcUrl", tcUrl);
        writeAmfObjectBoolean(connectBody, "fpad", false);
        writeAmfObjectNumber(connectBody, "capabilities", 15.0);
        writeAmfObjectNumber(connectBody, "audioCodecs", 3575.0);
        writeAmfObjectNumber(connectBody, "videoCodecs", 252.0);
        writeAmfObjectNumber(connectBody, "videoFunction", 1.0);
        writeAmfObjectNumber(connectBody, "objectEncoding", 0.0);
        writeAmfObjectEnd(connectBody);
        sendRtmpPacket(out, 3, 0, 0x14, 0, connectBody.toByteArray());

        byte[] connectResp = readAvailableBytes(in, 800);
        String connectRespStr = new String(connectResp, StandardCharsets.ISO_8859_1);
        if (connectRespStr.contains("NetConnection.Connect.Rejected")
                || connectRespStr.contains("NetConnection.Connect.Failed")) {
            throw new IOException("Server rejected RTMP connection");
        }

        // Window Acknowledgement Size (2,500,000)
        ByteArrayOutputStream was = new ByteArrayOutputStream();
        DataOutputStream wasd = new DataOutputStream(was);
        wasd.writeInt(2_500_000);
        sendRtmpPacket(out, 2, 0, 0x05, 0, was.toByteArray());

        // releaseStream
        ByteArrayOutputStream relBody = new ByteArrayOutputStream();
        writeAmfString(relBody, "releaseStream");
        writeAmfNumber(relBody, 2.0);
        relBody.write(0x05);
        writeAmfString(relBody, streamKey);
        sendRtmpPacket(out, 3, 0, 0x14, 0, relBody.toByteArray());

        // FCPublish
        ByteArrayOutputStream fcpBody = new ByteArrayOutputStream();
        writeAmfString(fcpBody, "FCPublish");
        writeAmfNumber(fcpBody, 3.0);
        fcpBody.write(0x05);
        writeAmfString(fcpBody, streamKey);
        sendRtmpPacket(out, 3, 0, 0x14, 0, fcpBody.toByteArray());

        // createStream
        ByteArrayOutputStream createBody = new ByteArrayOutputStream();
        writeAmfString(createBody, "createStream");
        writeAmfNumber(createBody, 4.0);
        createBody.write(0x05); // Null
        sendRtmpPacket(out, 3, 0, 0x14, 0, createBody.toByteArray());
        byte[] createResp = readAvailableBytes(in, 600);
        publishedStreamId = parseStreamIdFromResult(createResp, 1);

        // publish
        ByteArrayOutputStream pubBody = new ByteArrayOutputStream();
        writeAmfString(pubBody, "publish");
        writeAmfNumber(pubBody, 5.0);
        pubBody.write(0x05); // Null
        writeAmfString(pubBody, streamKey);
        writeAmfString(pubBody, "live");
        sendRtmpPacket(out, 8, 0, 0x14, publishedStreamId, pubBody.toByteArray());

        byte[] pubResp = readAvailableBytes(in, 800);
        String pubRespStr = new String(pubResp, StandardCharsets.ISO_8859_1);
        if (pubRespStr.contains("NetStream.Publish.BadName")
                || pubRespStr.contains("NetStream.Publish.Rejected")
                || pubRespStr.contains("NetStream.Failed")) {
            throw new IOException("Invalid stream key or publish rejected");
        }
    }

    private byte[] readAvailableBytes(InputStream in, long waitMs) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            long deadline = System.currentTimeMillis() + waitMs;
            byte[] buf = new byte[4096];
            while (System.currentTimeMillis() < deadline) {
                if (in.available() > 0) {
                    int r = in.read(buf, 0, Math.min(buf.length, in.available()));
                    if (r > 0) {
                        bos.write(buf, 0, r);
                        // Give server 80ms more for any trailing chunk
                        Thread.sleep(80);
                        continue;
                    }
                }
                if (bos.size() > 0) {
                    break;
                }
                Thread.sleep(40);
            }
        } catch (Exception ignored) {
        }
        return bos.toByteArray();
    }

    private static int parseStreamIdFromResult(byte[] resp, int fallback) {
        // Look for AMF0 "_result", txId=4.0 (0x40 0x10 0x00...), Null (0x05), Number (0x00 + 8-byte double)
        for (int i = 0; i + 10 < resp.length; i++) {
            if (resp[i] == 0x05 && resp[i + 1] == 0x00) {
                long bits = 0;
                for (int b = 0; b < 8; b++) {
                    bits = (bits << 8) | (resp[i + 2 + b] & 0xFFL);
                }
                double val = Double.longBitsToDouble(bits);
                if (val >= 1.0 && val <= 100.0 && val == Math.floor(val)) {
                    return (int) val;
                }
            }
        }
        return fallback;
    }

    private void sendMetaData(OutputStream out, MediaFormat vFmt, MediaFormat aFmt) throws IOException {
        int width = vFmt.containsKey(MediaFormat.KEY_WIDTH) ? vFmt.getInteger(MediaFormat.KEY_WIDTH) : 1280;
        int height = vFmt.containsKey(MediaFormat.KEY_HEIGHT) ? vFmt.getInteger(MediaFormat.KEY_HEIGHT) : 720;
        int fps = vFmt.containsKey(MediaFormat.KEY_FRAME_RATE) ? vFmt.getInteger(MediaFormat.KEY_FRAME_RATE) : 30;
        int sampleRate = (aFmt != null && aFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE))
                ? aFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;

        ByteArrayOutputStream meta = new ByteArrayOutputStream();
        writeAmfString(meta, "@setDataFrame");
        writeAmfString(meta, "onMetaData");
        meta.write(0x08); // ECMAArray
        meta.write(0); meta.write(0); meta.write(0); meta.write(7);
        writeAmfObjectNumber(meta, "width", width);
        writeAmfObjectNumber(meta, "height", height);
        writeAmfObjectNumber(meta, "framerate", fps);
        writeAmfObjectNumber(meta, "videocodecid", 7.0);
        writeAmfObjectNumber(meta, "audiocodecid", 10.0);
        writeAmfObjectNumber(meta, "audiosamplerate", sampleRate);
        writeAmfObjectBoolean(meta, "stereo", true);
        writeAmfObjectEnd(meta);
        sendRtmpPacket(out, 4, 0, 0x12, publishedStreamId, meta.toByteArray());
    }

    private void performHandshake(InputStream in, OutputStream out) throws IOException {
        byte[] c0c1 = new byte[1537];
        c0c1[0] = 0x03;
        new Random().nextBytes(c0c1);
        c0c1[0] = 0x03;
        // Zero out timestamp & version bytes [1..8]
        for (int i = 1; i <= 8; i++) {
            c0c1[i] = 0;
        }
        out.write(c0c1);
        out.flush();

        byte[] s0s1s2 = new byte[1 + 1536 + 1536];
        int read = 0;
        while (read < s0s1s2.length) {
            int r = in.read(s0s1s2, read, s0s1s2.length - read);
            if (r < 0) {
                throw new IOException("RTMP handshake EOF");
            }
            read += r;
        }

        // Send C2 = echo S1
        out.write(s0s1s2, 1, 1536);
        out.flush();
    }

    private void drainAvailable(InputStream in, long waitMs) {
        try {
            Thread.sleep(waitMs);
            byte[] buf = new byte[4096];
            while (in.available() > 0) {
                int r = in.read(buf, 0, Math.min(buf.length, in.available()));
                if (r <= 0) break;
            }
        } catch (Exception ignored) {
        }
    }

    private void sendVideoSequenceHeader(OutputStream out, MediaFormat format) throws IOException {
        ByteBuffer csd0 = format.getByteBuffer("csd-0");
        ByteBuffer csd1 = format.getByteBuffer("csd-1");
        if (csd0 == null) {
            return;
        }
        byte[] sps = stripStartCode(toByteArray(csd0));
        byte[] pps = csd1 != null ? stripStartCode(toByteArray(csd1)) : new byte[0];
        if (sps.length < 4) {
            return;
        }

        ByteArrayOutputStream avcc = new ByteArrayOutputStream();
        // FLV VideoTagHeader: keyframe (1) + AVC (7) = 0x17, AVCPacketType = 0 (seq header), CTS = 0
        avcc.write(0x17);
        avcc.write(0x00);
        avcc.write(0x00);
        avcc.write(0x00);
        avcc.write(0x00);

        // AVCDecoderConfigurationRecord
        avcc.write(0x01); // configurationVersion
        avcc.write(sps[1]); // AVCProfileIndication
        avcc.write(sps[2]); // profile_compatibility
        avcc.write(sps[3]); // AVCLevelIndication
        avcc.write(0xFF); // lengthSizeMinusOne = 3 (4 bytes)
        avcc.write(0xE1); // numOfSequenceParameterSets = 1
        avcc.write((sps.length >> 8) & 0xFF);
        avcc.write(sps.length & 0xFF);
        avcc.write(sps);
        if (pps.length > 0) {
            avcc.write(0x01);
            avcc.write((pps.length >> 8) & 0xFF);
            avcc.write(pps.length & 0xFF);
            avcc.write(pps);
        } else {
            avcc.write(0x00);
        }

        sendRtmpPacket(out, 4, 0, 0x09, publishedStreamId, avcc.toByteArray());
    }

    private void sendAudioSequenceHeader(OutputStream out, MediaFormat format) throws IOException {
        ByteBuffer csd0 = format.getByteBuffer("csd-0");
        if (csd0 == null) {
            return;
        }
        byte[] asc = toByteArray(csd0);
        ByteArrayOutputStream aac = new ByteArrayOutputStream();
        // SoundFormat=10 (AAC), Rate=3 (44kHz), Size=1 (16-bit), Type=1 (Stereo) => 0xAF
        aac.write(0xAF);
        aac.write(0x00); // AACPacketType = 0 (AudioSpecificConfig)
        aac.write(asc);
        sendRtmpPacket(out, 4, 0, 0x08, publishedStreamId, aac.toByteArray());
    }

    private void sendVideoFrame(OutputStream out, FramePacket pkt) throws IOException {
        List<byte[]> nalus = splitAnnexBNalus(pkt.data);
        if (nalus.isEmpty()) {
            return;
        }
        ByteArrayOutputStream tag = new ByteArrayOutputStream();
        tag.write(pkt.isKeyframe ? 0x17 : 0x27);
        tag.write(0x01); // AVC NALU
        tag.write(0x00);
        tag.write(0x00);
        tag.write(0x00);
        for (byte[] nalu : nalus) {
            int len = nalu.length;
            tag.write((len >> 24) & 0xFF);
            tag.write((len >> 16) & 0xFF);
            tag.write((len >> 8) & 0xFF);
            tag.write(len & 0xFF);
            tag.write(nalu);
        }
        sendRtmpPacket(out, 4, (int) pkt.timestampMs, 0x09, publishedStreamId, tag.toByteArray());
    }

    private void sendAudioFrame(OutputStream out, FramePacket pkt) throws IOException {
        ByteArrayOutputStream tag = new ByteArrayOutputStream(2 + pkt.data.length);
        tag.write(0xAF);
        tag.write(0x01); // Raw AAC
        tag.write(pkt.data);
        sendRtmpPacket(out, 4, (int) pkt.timestampMs, 0x08, publishedStreamId, tag.toByteArray());
    }

    private void sendRtmpPacket(OutputStream out, int chunkStreamId, int timestampMs,
                                int messageTypeId, int streamId, byte[] payload) throws IOException {
        int len = payload.length;
        int offset = 0;
        boolean first = true;
        while (offset < len || first) {
            if (first) {
                // fmt = 0 (11-byte header)
                out.write(chunkStreamId & 0x3F);
                int ts = Math.min(timestampMs, 0xFFFFFF);
                out.write((ts >> 16) & 0xFF);
                out.write((ts >> 8) & 0xFF);
                out.write(ts & 0xFF);
                out.write((len >> 16) & 0xFF);
                out.write((len >> 8) & 0xFF);
                out.write(len & 0xFF);
                out.write(messageTypeId & 0xFF);
                // streamId little-endian
                out.write(streamId & 0xFF);
                out.write((streamId >> 8) & 0xFF);
                out.write((streamId >> 16) & 0xFF);
                out.write((streamId >> 24) & 0xFF);
                first = false;
            } else {
                // fmt = 3 (0-byte header)
                out.write(0xC0 | (chunkStreamId & 0x3F));
            }
            int chunk = Math.min(CHUNK_SIZE, len - offset);
            if (chunk > 0) {
                out.write(payload, offset, chunk);
            }
            offset += chunk;
            if (len == 0) break;
        }
        out.flush();
    }

    private static byte[] toByteArray(ByteBuffer buf) {
        ByteBuffer dup = buf.duplicate();
        dup.clear();
        byte[] out = new byte[dup.remaining()];
        dup.get(out);
        return out;
    }

    private static byte[] stripStartCode(byte[] data) {
        int offset = 0;
        if (data.length >= 4 && data[0] == 0 && data[1] == 0 && data[2] == 0 && data[3] == 1) {
            offset = 4;
        } else if (data.length >= 3 && data[0] == 0 && data[1] == 0 && data[2] == 1) {
            offset = 3;
        }
        byte[] out = new byte[data.length - offset];
        System.arraycopy(data, offset, out, 0, out.length);
        return out;
    }

    private static List<byte[]> splitAnnexBNalus(byte[] data) {
        List<byte[]> result = new ArrayList<>();
        int i = 0;
        int naluStart = -1;
        while (i < data.length) {
            int startCodeLen = 0;
            if (i + 3 < data.length && data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 0 && data[i + 3] == 1) {
                startCodeLen = 4;
            } else if (i + 2 < data.length && data[i] == 0 && data[i + 1] == 0 && data[i + 2] == 1) {
                startCodeLen = 3;
            }
            if (startCodeLen > 0) {
                if (naluStart >= 0 && i > naluStart) {
                    byte[] nalu = new byte[i - naluStart];
                    System.arraycopy(data, naluStart, nalu, 0, nalu.length);
                    result.add(nalu);
                }
                i += startCodeLen;
                naluStart = i;
            } else {
                i++;
            }
        }
        if (naluStart >= 0 && naluStart < data.length) {
            byte[] nalu = new byte[data.length - naluStart];
            System.arraycopy(data, naluStart, nalu, 0, nalu.length);
            result.add(nalu);
        } else if (result.isEmpty() && data.length > 0) {
            result.add(data);
        }
        return result;
    }

    private static void writeAmfString(ByteArrayOutputStream out, String s) throws IOException {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        out.write(0x02);
        out.write((b.length >> 8) & 0xFF);
        out.write(b.length & 0xFF);
        out.write(b);
    }

    private static void writeAmfNumber(ByteArrayOutputStream out, double val) {
        long bits = Double.doubleToRawLongBits(val);
        out.write(0x00);
        for (int i = 7; i >= 0; i--) {
            out.write((int) ((bits >> (i * 8)) & 0xFF));
        }
    }

    private static void writeAmfObjectProperty(ByteArrayOutputStream out, String key, String val) throws IOException {
        byte[] kb = key.getBytes(StandardCharsets.UTF_8);
        out.write((kb.length >> 8) & 0xFF);
        out.write(kb.length & 0xFF);
        out.write(kb);
        writeAmfString(out, val);
    }

    private static void writeAmfObjectNumber(ByteArrayOutputStream out, String key, double val) throws IOException {
        byte[] kb = key.getBytes(StandardCharsets.UTF_8);
        out.write((kb.length >> 8) & 0xFF);
        out.write(kb.length & 0xFF);
        out.write(kb);
        writeAmfNumber(out, val);
    }

    private static void writeAmfObjectBoolean(ByteArrayOutputStream out, String key, boolean val) throws IOException {
        byte[] kb = key.getBytes(StandardCharsets.UTF_8);
        out.write((kb.length >> 8) & 0xFF);
        out.write(kb.length & 0xFF);
        out.write(kb);
        out.write(0x01);
        out.write(val ? 1 : 0);
    }

    private static void writeAmfObjectEnd(ByteArrayOutputStream out) {
        out.write(0x00);
        out.write(0x00);
        out.write(0x09);
    }

    private void closeSocketQuietly() {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            socket = null;
        }
    }
}
