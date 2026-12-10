package com.example.screenrecorder.recorder;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.net.Uri;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.Matrix;
import android.view.Surface;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.HashMap;

/**
 * Trims a video by time range [startMs, endMs] and optionally crops it spatially
 * to a centered (cropWidth x cropHeight) resolution using hardware-accelerated
 * MediaCodec + OpenGL ES 2.0.
 */
public class VideoTrimHelper {

    public interface TrimCallback {
        void onProgress(int percent);
        void onSuccess(File savedFile);
        void onError(Exception e);
    }

    private static final int EGL_RECORDABLE_ANDROID = 0x3142;

    private static final String VERTEX_SHADER =
            "uniform mat4 uTexMatrix;\n" +
            "uniform vec2 uCropOffset;\n" +
            "uniform vec2 uCropScale;\n" +
            "attribute vec4 aPosition;\n" +
            "attribute vec4 aTexCoord;\n" +
            "varying vec2 vTexCoord;\n" +
            "void main() {\n" +
            "    gl_Position = aPosition;\n" +
            "    vec2 cropped = uCropOffset + aTexCoord.xy * uCropScale;\n" +
            "    vTexCoord = (uTexMatrix * vec4(cropped, 0.0, 1.0)).xy;\n" +
            "}\n";

    private static final String FRAGMENT_SHADER =
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float;\n" +
            "varying vec2 vTexCoord;\n" +
            "uniform samplerExternalOES sTexture;\n" +
            "void main() {\n" +
            "    gl_FragColor = texture2D(sTexture, vTexCoord);\n" +
            "}\n";

    private static final float[] QUAD_COORDS = {
            -1f, -1f,
             1f, -1f,
            -1f,  1f,
             1f,  1f
    };

    private static final float[] TEX_COORDS = {
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f
    };

    public static void trimAndCropVideo(Context context, Uri srcUri, File destFile,
                                          long startMs, long endMs,
                                          float cropLeft, float cropTop,
                                          float cropRight, float cropBottom,
                                          TrimCallback callback) {
        new Thread(() -> {
            try {
                MediaMetadataRetriever retriever = new MediaMetadataRetriever();
                retriever.setDataSource(context, srcUri);
                int rawW = parseIntSafe(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH), 0);
                int rawH = parseIntSafe(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT), 0);
                int rotation = parseIntSafe(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION), 0);
                retriever.release();

                int dispW = (rotation == 90 || rotation == 270) ? rawH : rawW;
                int dispH = (rotation == 90 || rotation == 270) ? rawW : rawH;

                boolean needsSpatialCrop = dispW > 0 && dispH > 0
                        && (cropLeft > 0.01f || cropTop > 0.01f || cropRight < 0.99f || cropBottom < 0.99f);

                if (!needsSpatialCrop) {
                    fastTrimOnly(context, srcUri, destFile, startMs, endMs, rotation, callback);
                } else {
                    int outW = align16(Math.round((cropRight - cropLeft) * dispW));
                    int outH = align16(Math.round((cropBottom - cropTop) * dispH));
                    transcodeWithSpatialCrop(context, srcUri, destFile, startMs, endMs,
                            cropLeft, cropTop, cropRight, cropBottom, outW, outH, callback);
                }
            } catch (Exception e) {
                if (destFile.exists()) {
                    destFile.delete();
                }
                if (callback != null) {
                    callback.onError(e);
                }
            }
        }, "VideoTrimCropThread").start();
    }

    private static void fastTrimOnly(Context context, Uri srcUri, File destFile,
                                     long startMs, long endMs, int rotation,
                                     TrimCallback callback) throws Exception {
        MediaExtractor extractor = new MediaExtractor();
        MediaMuxer muxer = null;
        try {
            extractor.setDataSource(context, srcUri, null);
            int trackCount = extractor.getTrackCount();

            muxer = new MediaMuxer(destFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            if (rotation != 0) {
                muxer.setOrientationHint(rotation);
            }

            HashMap<Integer, Integer> indexMap = new HashMap<>();
            int maxBufferSize = 1024 * 1024;
            for (int i = 0; i < trackCount; i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    maxBufferSize = Math.max(maxBufferSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE));
                }
                indexMap.put(i, muxer.addTrack(format));
            }
            muxer.start();

            long startUs = startMs * 1000L;
            long endUs = endMs * 1000L;
            long totalTrimUs = Math.max(1L, endUs - startUs);

            ByteBuffer buffer = ByteBuffer.allocateDirect(maxBufferSize);
            MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();

            for (int i = 0; i < trackCount; i++) {
                extractor.selectTrack(i);
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);

                while (true) {
                    bufferInfo.offset = 0;
                    bufferInfo.size = extractor.readSampleData(buffer, 0);
                    if (bufferInfo.size < 0) {
                        break;
                    }
                    long sampleTimeUs = extractor.getSampleTime();
                    if (sampleTimeUs >= endUs) {
                        break;
                    }
                    if (sampleTimeUs >= startUs) {
                        bufferInfo.presentationTimeUs = sampleTimeUs - startUs;
                        bufferInfo.flags = extractor.getSampleFlags();
                        muxer.writeSampleData(indexMap.get(i), buffer, bufferInfo);

                        if (callback != null && i == 0) {
                            int progress = (int) Math.min(100, Math.max(0,
                                    ((sampleTimeUs - startUs) * 100L) / totalTrimUs));
                            callback.onProgress(progress);
                        }
                    }
                    extractor.advance();
                }
                extractor.unselectTrack(i);
            }

            muxer.stop();
            muxer.release();
            extractor.release();

            if (callback != null) {
                callback.onSuccess(destFile);
            }
        } catch (Exception e) {
            if (muxer != null) {
                try { muxer.release(); } catch (Exception ignored) {}
            }
            try { extractor.release(); } catch (Exception ignored) {}
            throw e;
        }
    }

    private static void transcodeWithSpatialCrop(Context context, Uri srcUri, File destFile,
                                                 long startMs, long endMs,
                                                 float cropLeft, float cropTop,
                                                 float cropRight, float cropBottom,
                                                 int outW, int outH,
                                                 TrimCallback callback) throws Exception {
        MediaExtractor videoExtractor = new MediaExtractor();
        MediaExtractor audioExtractor = new MediaExtractor();
        MediaCodec decoder = null;
        MediaCodec encoder = null;
        MediaMuxer muxer = null;

        EGLDisplay eglDisplay = EGL14.EGL_NO_DISPLAY;
        EGLContext eglContext = EGL14.EGL_NO_CONTEXT;
        EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;
        Surface encoderInputSurface = null;
        Surface decoderOutputSurface = null;
        SurfaceTexture surfaceTexture = null;

        try {
            videoExtractor.setDataSource(context, srcUri, null);
            int videoTrackIdx = -1;
            MediaFormat srcVideoFormat = null;
            for (int i = 0; i < videoExtractor.getTrackCount(); i++) {
                MediaFormat fmt = videoExtractor.getTrackFormat(i);
                String mime = fmt.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("video/")) {
                    videoTrackIdx = i;
                    srcVideoFormat = fmt;
                    break;
                }
            }
            if (videoTrackIdx < 0 || srcVideoFormat == null) {
                throw new IllegalStateException("No video track found");
            }

            audioExtractor.setDataSource(context, srcUri, null);
            int audioTrackIdx = -1;
            MediaFormat srcAudioFormat = null;
            for (int i = 0; i < audioExtractor.getTrackCount(); i++) {
                MediaFormat fmt = audioExtractor.getTrackFormat(i);
                String mime = fmt.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    audioTrackIdx = i;
                    srcAudioFormat = fmt;
                    break;
                }
            }

            muxer = new MediaMuxer(destFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int muxAudioTrack = -1;
            if (srcAudioFormat != null) {
                muxAudioTrack = muxer.addTrack(srcAudioFormat);
            }

            int fps = srcVideoFormat.containsKey(MediaFormat.KEY_FRAME_RATE)
                    ? srcVideoFormat.getInteger(MediaFormat.KEY_FRAME_RATE) : 30;
            int bitrate = Math.max(2_000_000, outW * outH * 4);
            MediaFormat encFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outW, outH);
            encFormat.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            encFormat.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
            encFormat.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
            encFormat.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            encoder.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoderInputSurface = encoder.createInputSurface();
            encoder.start();

            // Initialize EGL on this worker thread
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            int[] ver = new int[2];
            EGL14.eglInitialize(eglDisplay, ver, 0, ver, 1);
            int[] attribs = {
                    EGL14.EGL_RED_SIZE, 8,
                    EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL_RECORDABLE_ANDROID, 1,
                    EGL14.EGL_NONE
            };
            EGLConfig[] configs = new EGLConfig[1];
            int[] numConfigs = new int[1];
            EGL14.eglChooseConfig(eglDisplay, attribs, 0, configs, 0, 1, numConfigs, 0);
            eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT,
                    new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, configs[0], encoderInputSurface,
                    new int[]{EGL14.EGL_NONE}, 0);
            EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext);

            int[] texIds = new int[1];
            GLES20.glGenTextures(1, texIds, 0);
            int oesTexId = texIds[0];
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);

            int program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER);
            int posHandle = GLES20.glGetAttribLocation(program, "aPosition");
            int texHandle = GLES20.glGetAttribLocation(program, "aTexCoord");
            int texMatrixHandle = GLES20.glGetUniformLocation(program, "uTexMatrix");
            int cropOffsetHandle = GLES20.glGetUniformLocation(program, "uCropOffset");
            int cropScaleHandle = GLES20.glGetUniformLocation(program, "uCropScale");

            FloatBuffer quadBuf = ByteBuffer.allocateDirect(QUAD_COORDS.length * 4)
                    .order(ByteOrder.nativeOrder()).asFloatBuffer();
            quadBuf.put(QUAD_COORDS).position(0);
            FloatBuffer texBuf = ByteBuffer.allocateDirect(TEX_COORDS.length * 4)
                    .order(ByteOrder.nativeOrder()).asFloatBuffer();
            texBuf.put(TEX_COORDS).position(0);

            surfaceTexture = new SurfaceTexture(oesTexId);
            final Object frameLock = new Object();
            final boolean[] frameReady = {false};
            surfaceTexture.setOnFrameAvailableListener(st -> {
                synchronized (frameLock) {
                    frameReady[0] = true;
                    frameLock.notifyAll();
                }
            });
            decoderOutputSurface = new Surface(surfaceTexture);

            String videoMime = srcVideoFormat.getString(MediaFormat.KEY_MIME);
            decoder = MediaCodec.createDecoderByType(videoMime);
            decoder.configure(srcVideoFormat, decoderOutputSurface, null, 0);
            decoder.start();

            long startUs = startMs * 1000L;
            long endUs = endMs * 1000L;
            long totalTrimUs = Math.max(1L, endUs - startUs);

            videoExtractor.selectTrack(videoTrackIdx);
            videoExtractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);

            MediaCodec.BufferInfo decInfo = new MediaCodec.BufferInfo();
            MediaCodec.BufferInfo encInfo = new MediaCodec.BufferInfo();
            float[] texMatrix = new float[16];
            float cropOffsetX = cropLeft;
            float cropOffsetY = 1.0f - cropBottom;
            float cropScaleX = cropRight - cropLeft;
            float cropScaleY = cropBottom - cropTop;

            int muxVideoTrack = -1;
            boolean muxerStarted = false;
            boolean inputDone = false;
            boolean decoderDone = false;
            boolean encoderDone = false;

            while (!encoderDone) {
                if (!inputDone) {
                    int inIdx = decoder.dequeueInputBuffer(10_000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = decoder.getInputBuffer(inIdx);
                        int sampleSize = videoExtractor.readSampleData(inBuf, 0);
                        long sampleTime = videoExtractor.getSampleTime();
                        if (sampleSize < 0 || sampleTime >= endUs) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, sampleSize, sampleTime, 0);
                            videoExtractor.advance();
                        }
                    }
                }

                if (!decoderDone) {
                    int outIdx = decoder.dequeueOutputBuffer(decInfo, 10_000);
                    if (outIdx >= 0) {
                        boolean doRender = (decInfo.size != 0) && (decInfo.presentationTimeUs >= startUs);
                        decoder.releaseOutputBuffer(outIdx, doRender);
                        if (doRender) {
                            synchronized (frameLock) {
                                long deadline = System.currentTimeMillis() + 500;
                                while (!frameReady[0] && System.currentTimeMillis() < deadline) {
                                    frameLock.wait(50);
                                }
                                frameReady[0] = false;
                            }
                            surfaceTexture.updateTexImage();
                            surfaceTexture.getTransformMatrix(texMatrix);

                            GLES20.glViewport(0, 0, outW, outH);
                            GLES20.glUseProgram(program);
                            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
                            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId);
                            GLES20.glUniformMatrix4fv(texMatrixHandle, 1, false, texMatrix, 0);
                            GLES20.glUniform2f(cropOffsetHandle, cropOffsetX, cropOffsetY);
                            GLES20.glUniform2f(cropScaleHandle, cropScaleX, cropScaleY);

                            GLES20.glEnableVertexAttribArray(posHandle);
                            GLES20.glVertexAttribPointer(posHandle, 2, GLES20.GL_FLOAT, false, 0, quadBuf);
                            GLES20.glEnableVertexAttribArray(texHandle);
                            GLES20.glVertexAttribPointer(texHandle, 2, GLES20.GL_FLOAT, false, 0, texBuf);
                            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);

                            long ptsNs = Math.max(0L, (decInfo.presentationTimeUs - startUs) * 1000L);
                            EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, ptsNs);
                            EGL14.eglSwapBuffers(eglDisplay, eglSurface);

                            if (callback != null) {
                                int pct = (int) Math.min(95, Math.max(0,
                                        ((decInfo.presentationTimeUs - startUs) * 95L) / totalTrimUs));
                                callback.onProgress(pct);
                            }
                        }
                        if ((decInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            encoder.signalEndOfInputStream();
                            decoderDone = true;
                        }
                    }
                }

                while (true) {
                    int encOutIdx = encoder.dequeueOutputBuffer(encInfo, 0);
                    if (encOutIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        break;
                    } else if (encOutIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        muxVideoTrack = muxer.addTrack(encoder.getOutputFormat());
                        muxer.start();
                        muxerStarted = true;
                    } else if (encOutIdx >= 0) {
                        ByteBuffer encoded = encoder.getOutputBuffer(encOutIdx);
                        if ((encInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            encInfo.size = 0;
                        }
                        if (encInfo.size > 0 && muxerStarted && encoded != null) {
                            encoded.position(encInfo.offset);
                            encoded.limit(encInfo.offset + encInfo.size);
                            muxer.writeSampleData(muxVideoTrack, encoded, encInfo);
                        }
                        encoder.releaseOutputBuffer(encOutIdx, false);
                        if ((encInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            encoderDone = true;
                            break;
                        }
                    }
                }
            }

            // Copy audio track for [startUs, endUs]
            if (muxAudioTrack >= 0 && muxerStarted) {
                audioExtractor.selectTrack(audioTrackIdx);
                audioExtractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                ByteBuffer audioBuf = ByteBuffer.allocateDirect(256 * 1024);
                MediaCodec.BufferInfo audioInfo = new MediaCodec.BufferInfo();
                while (true) {
                    audioInfo.offset = 0;
                    audioInfo.size = audioExtractor.readSampleData(audioBuf, 0);
                    if (audioInfo.size < 0) {
                        break;
                    }
                    long sampleTime = audioExtractor.getSampleTime();
                    if (sampleTime >= endUs) {
                        break;
                    }
                    if (sampleTime >= startUs) {
                        audioInfo.presentationTimeUs = sampleTime - startUs;
                        audioInfo.flags = audioExtractor.getSampleFlags();
                        muxer.writeSampleData(muxAudioTrack, audioBuf, audioInfo);
                    }
                    audioExtractor.advance();
                }
                audioExtractor.unselectTrack(audioTrackIdx);
            }

            if (callback != null) {
                callback.onProgress(100);
                callback.onSuccess(destFile);
            }
        } finally {
            if (decoder != null) {
                try { decoder.stop(); } catch (Exception ignored) {}
                try { decoder.release(); } catch (Exception ignored) {}
            }
            if (encoder != null) {
                try { encoder.stop(); } catch (Exception ignored) {}
                try { encoder.release(); } catch (Exception ignored) {}
            }
            if (muxer != null) {
                try { muxer.stop(); } catch (Exception ignored) {}
                try { muxer.release(); } catch (Exception ignored) {}
            }
            try { videoExtractor.release(); } catch (Exception ignored) {}
            try { audioExtractor.release(); } catch (Exception ignored) {}
            if (decoderOutputSurface != null) decoderOutputSurface.release();
            if (surfaceTexture != null) surfaceTexture.release();
            if (encoderInputSurface != null) encoderInputSurface.release();
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface);
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext);
                EGL14.eglTerminate(eglDisplay);
            }
        }
    }

    private static int createProgram(String vs, String fs) {
        int v = loadShader(GLES20.GL_VERTEX_SHADER, vs);
        int f = loadShader(GLES20.GL_FRAGMENT_SHADER, fs);
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, v);
        GLES20.glAttachShader(p, f);
        GLES20.glLinkProgram(p);
        return p;
    }

    private static int loadShader(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        return s;
    }

    private static int align16(int v) {
        return Math.max(16, (v / 16) * 16);
    }

    private static int parseIntSafe(String s, int fallback) {
        if (s == null) return fallback;
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
