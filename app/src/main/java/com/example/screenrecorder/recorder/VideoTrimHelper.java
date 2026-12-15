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
import android.opengl.GLUtils;
import android.opengl.Matrix;
import android.view.Surface;

import com.example.screenrecorder.settings.WatermarkSettings;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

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

    private static final String WM_VERTEX_SHADER =
            "attribute vec4 aPosition;\n" +
            "attribute vec2 aTexCoord;\n" +
            "varying vec2 vTexCoord;\n" +
            "void main() {\n" +
            "    gl_Position = aPosition;\n" +
            "    vTexCoord = aTexCoord;\n" +
            "}\n";

    private static final String WM_FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "varying vec2 vTexCoord;\n" +
            "uniform sampler2D uWmTexture;\n" +
            "void main() {\n" +
            "    gl_FragColor = texture2D(uWmTexture, vTexCoord);\n" +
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
        trimAndCropVideo(context, srcUri, destFile, startMs, endMs,
                cropLeft, cropTop, cropRight, cropBottom, 1.0f, callback);
    }

    public static void trimAndCropVideo(Context context, Uri srcUri, File destFile,
                                          long startMs, long endMs,
                                          float cropLeft, float cropTop,
                                          float cropRight, float cropBottom,
                                          float playbackSpeed,
                                          TrimCallback callback) {
        trimAndCropVideo(context, srcUri, destFile, startMs, endMs,
                cropLeft, cropTop, cropRight, cropBottom, playbackSpeed,
                null, 1.0f, 0.85f, callback);
    }

    public static void trimAndCropVideo(Context context, Uri srcUri, File destFile,
                                          long startMs, long endMs,
                                          float cropLeft, float cropTop,
                                          float cropRight, float cropBottom,
                                          float playbackSpeed,
                                          Uri extraAudioUri,
                                          float originalAudioVol,
                                          float extraAudioVol,
                                          TrimCallback callback) {
        trimAndCropVideo(context, srcUri, destFile, startMs, endMs,
                cropLeft, cropTop, cropRight, cropBottom, playbackSpeed,
                extraAudioUri, true, originalAudioVol, extraAudioVol, callback);
    }

    public static void trimAndCropVideo(Context context, Uri srcUri, File destFile,
                                          long startMs, long endMs,
                                          float cropLeft, float cropTop,
                                          float cropRight, float cropBottom,
                                          float playbackSpeed,
                                          Uri extraAudioUri,
                                          boolean useDefaultAudio,
                                          float originalAudioVol,
                                          float extraAudioVol,
                                          TrimCallback callback) {
        final float speed = Math.max(0.5f, Math.min(3.0f, playbackSpeed <= 0f ? 1.0f : playbackSpeed));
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
                boolean needsSpeedChange = Math.abs(speed - 1.0f) > 0.01f;
                boolean needsAudioMix = (extraAudioUri != null || useDefaultAudio);

                if (!needsSpatialCrop && !needsSpeedChange && !needsAudioMix) {
                    fastTrimOnly(context, srcUri, destFile, startMs, endMs, rotation, callback);
                } else {
                    int outW = align16(Math.round((cropRight - cropLeft) * dispW));
                    int outH = align16(Math.round((cropBottom - cropTop) * dispH));
                    transcodeWithSpatialCrop(context, srcUri, destFile, startMs, endMs,
                            cropLeft, cropTop, cropRight, cropBottom, outW, outH, speed,
                            extraAudioUri, useDefaultAudio, originalAudioVol, extraAudioVol, callback);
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
                                                 int outW, int outH, float speed,
                                                 Uri extraAudioUri,
                                                 boolean useDefaultAudio,
                                                 float originalAudioVol,
                                                 float extraAudioVol,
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

            long startUs = startMs * 1000L;
            long endUs = endMs * 1000L;
            boolean speedChanged = Math.abs(speed - 1.0f) > 0.01f;
            SpeedAudioResult speedAudio = null;
            if (extraAudioUri != null || useDefaultAudio) {
                speedAudio = mixExtraAudioToAac(context, audioExtractor, audioTrackIdx, srcAudioFormat,
                        startUs, endUs, speed, extraAudioUri, useDefaultAudio, originalAudioVol, extraAudioVol);
            } else if (srcAudioFormat != null && speedChanged) {
                speedAudio = transcodeAudioWithSpeed(audioExtractor, audioTrackIdx, srcAudioFormat, startUs, endUs, speed);
            }

            muxer = new MediaMuxer(destFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int muxAudioTrack = -1;
            if (speedAudio != null && speedAudio.outputFormat != null) {
                muxAudioTrack = muxer.addTrack(speedAudio.outputFormat);
            } else if (srcAudioFormat != null && !speedChanged && extraAudioUri == null && !useDefaultAudio) {
                muxAudioTrack = muxer.addTrack(srcAudioFormat);
            }

            int fps = 30;
            if (srcVideoFormat.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                try {
                    fps = srcVideoFormat.getInteger(MediaFormat.KEY_FRAME_RATE);
                } catch (ClassCastException e) {
                    fps = Math.round(srcVideoFormat.getFloat(MediaFormat.KEY_FRAME_RATE));
                }
            }
            if (fps <= 0) fps = 30;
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

            // Prepare default watermark overlay texture
            WatermarkSettings wmSettings = new WatermarkSettings(context);
            String wmText = wmSettings.getWatermarkText();
            if (wmText == null || wmText.trim().isEmpty()) {
                wmText = "Screen Recorder";
            }
            Bitmap wmBitmap = buildDefaultWatermarkBitmap(wmText, outW);
            int[] wmTexIds = new int[1];
            GLES20.glGenTextures(1, wmTexIds, 0);
            int wmTexId = wmTexIds[0];
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, wmTexId);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, wmBitmap, 0);
            int wmProg = createProgram(WM_VERTEX_SHADER, WM_FRAGMENT_SHADER);
            int wmPosHandle = GLES20.glGetAttribLocation(wmProg, "aPosition");
            int wmTexHandle = GLES20.glGetAttribLocation(wmProg, "aTexCoord");
            int wmSamplerHandle = GLES20.glGetUniformLocation(wmProg, "uWmTexture");

            float wmWFrac = Math.min(0.6f, (float) wmBitmap.getWidth() / outW);
            float wmHFrac = Math.min(0.2f, (float) wmBitmap.getHeight() / outH);
            float marginX = 0.04f;
            float marginY = 0.04f;
            float wmRight = 1.0f - marginX;
            float wmLeft = wmRight - wmWFrac * 2f;
            float wmBottom = -1.0f + marginY;
            float wmTop = wmBottom + wmHFrac * 2f;
            float[] wmQuad = {
                    wmLeft, wmBottom,
                    wmRight, wmBottom,
                    wmLeft, wmTop,
                    wmRight, wmTop
            };
            float[] wmTexCoords = {0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f};
            FloatBuffer wmQuadBuf = ByteBuffer.allocateDirect(wmQuad.length * 4)
                    .order(ByteOrder.nativeOrder()).asFloatBuffer();
            wmQuadBuf.put(wmQuad).position(0);
            FloatBuffer wmTexBuf = ByteBuffer.allocateDirect(wmTexCoords.length * 4)
                    .order(ByteOrder.nativeOrder()).asFloatBuffer();
            wmTexBuf.put(wmTexCoords).position(0);
            wmBitmap.recycle();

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

                            // Draw default watermark overlay
                            GLES20.glEnable(GLES20.GL_BLEND);
                            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
                            GLES20.glUseProgram(wmProg);
                            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
                            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, wmTexId);
                            GLES20.glUniform1i(wmSamplerHandle, 0);
                            GLES20.glEnableVertexAttribArray(wmPosHandle);
                            GLES20.glVertexAttribPointer(wmPosHandle, 2, GLES20.GL_FLOAT, false, 0, wmQuadBuf);
                            GLES20.glEnableVertexAttribArray(wmTexHandle);
                            GLES20.glVertexAttribPointer(wmTexHandle, 2, GLES20.GL_FLOAT, false, 0, wmTexBuf);
                            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
                            GLES20.glDisable(GLES20.GL_BLEND);

                            long ptsNs = Math.max(0L, (long) ((decInfo.presentationTimeUs - startUs) * 1000.0 / speed));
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
                    int encOutIdx = encoder.dequeueOutputBuffer(encInfo, decoderDone ? 10_000 : 0);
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

            if (!muxerStarted) {
                throw new IllegalStateException("No video frames were encoded in selected range");
            }

            // Write audio track (speed-adjusted or direct copy)
            if (muxAudioTrack >= 0) {
                if (speedAudio != null) {
                    for (int i = 0; i < speedAudio.packets.size(); i++) {
                        byte[] data = speedAudio.packets.get(i);
                        MediaCodec.BufferInfo info = speedAudio.infos.get(i);
                        muxer.writeSampleData(muxAudioTrack, ByteBuffer.wrap(data), info);
                    }
                } else {
                    audioExtractor.selectTrack(audioTrackIdx);
                    audioExtractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                    int maxAudioSize = 256 * 1024;
                    if (srcAudioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        maxAudioSize = Math.max(maxAudioSize, srcAudioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE));
                    }
                    ByteBuffer audioBuf = ByteBuffer.allocateDirect(maxAudioSize);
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
            }

            // Finalize and flush muxer BEFORE notifying callback
            decoder.stop();
            decoder.release();
            decoder = null;

            encoder.stop();
            encoder.release();
            encoder = null;

            muxer.stop();
            muxer.release();
            muxer = null;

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

    private static class SpeedAudioResult {
        MediaFormat outputFormat;
        final List<byte[]> packets = new ArrayList<>();
        final List<MediaCodec.BufferInfo> infos = new ArrayList<>();
    }

    private static SpeedAudioResult transcodeAudioWithSpeed(MediaExtractor extractor, int trackIdx,
                                                            MediaFormat srcFormat, long startUs,
                                                            long endUs, float speed) {
        SpeedAudioResult result = new SpeedAudioResult();
        MediaCodec decoder = null;
        MediaCodec encoder = null;
        try {
            String mime = srcFormat.getString(MediaFormat.KEY_MIME);
            if (mime == null) return null;
            int sampleRate = srcFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? srcFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = srcFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? srcFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;

            decoder = MediaCodec.createDecoderByType(mime);
            decoder.configure(srcFormat, null, null, 0);
            decoder.start();

            MediaFormat encFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels);
            encFormat.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            encFormat.setInteger(MediaFormat.KEY_BIT_RATE, 128_000);
            encFormat.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024);

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            encoder.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoder.start();

            extractor.selectTrack(trackIdx);
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);

            MediaCodec.BufferInfo decInfo = new MediaCodec.BufferInfo();
            MediaCodec.BufferInfo encInfo = new MediaCodec.BufferInfo();
            boolean inDone = false;
            boolean decDone = false;
            boolean encDone = false;

            double frameAccum = 0.0;
            long totalOutFrames = 0L;
            short[] prevFrame = new short[channels];
            boolean hasPrev = false;

            while (!encDone) {
                if (!inDone) {
                    int inIdx = decoder.dequeueInputBuffer(5_000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = decoder.getInputBuffer(inIdx);
                        int sz = extractor.readSampleData(inBuf, 0);
                        long pts = extractor.getSampleTime();
                        if (sz < 0 || pts >= endUs) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, sz, pts, 0);
                            extractor.advance();
                        }
                    }
                }

                if (!decDone) {
                    int outIdx = decoder.dequeueOutputBuffer(decInfo, 5_000);
                    if (outIdx >= 0) {
                        ByteBuffer pcmBuf = decoder.getOutputBuffer(outIdx);
                        if (decInfo.size > 0 && pcmBuf != null && decInfo.presentationTimeUs >= startUs) {
                            pcmBuf.position(decInfo.offset);
                            pcmBuf.limit(decInfo.offset + decInfo.size);
                            byte[] rawBytes = new byte[decInfo.size];
                            pcmBuf.get(rawBytes);

                            int numFrames = rawBytes.length / (2 * channels);
                            ByteBuffer le = ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN);
                            short[] samples = new short[numFrames * channels];
                            for (int i = 0; i < samples.length; i++) {
                                samples[i] = le.getShort();
                            }

                            // Resample PCM frames by speed factor
                            ByteArrayOutputStream outPcm = new ByteArrayOutputStream();
                            while (frameAccum < numFrames) {
                                int idx0 = (int) frameAccum;
                                double frac = frameAccum - idx0;
                                for (int c = 0; c < channels; c++) {
                                    short s0 = (idx0 == 0 && hasPrev) ? prevFrame[c] : samples[idx0 * channels + c];
                                    int idx1 = Math.min(numFrames - 1, idx0 + 1);
                                    short s1 = samples[idx1 * channels + c];
                                    short interp = (short) Math.max(-32768, Math.min(32767,
                                            Math.round(s0 + (s1 - s0) * frac)));
                                    outPcm.write(interp & 0xFF);
                                    outPcm.write((interp >> 8) & 0xFF);
                                }
                                frameAccum += speed;
                            }
                            frameAccum -= numFrames;
                            if (numFrames > 0) {
                                for (int c = 0; c < channels; c++) {
                                    prevFrame[c] = samples[(numFrames - 1) * channels + c];
                                }
                                hasPrev = true;
                            }

                            byte[] resampled = outPcm.toByteArray();
                            int offset = 0;
                            while (offset < resampled.length) {
                                int encInIdx = encoder.dequeueInputBuffer(10_000);
                                if (encInIdx >= 0) {
                                    ByteBuffer encInBuf = encoder.getInputBuffer(encInIdx);
                                    encInBuf.clear();
                                    int chunk = Math.min(encInBuf.remaining(), resampled.length - offset);
                                    encInBuf.put(resampled, offset, chunk);
                                    long ptsUs = (totalOutFrames * 1_000_000L) / sampleRate;
                                    encoder.queueInputBuffer(encInIdx, 0, chunk, ptsUs, 0);
                                    totalOutFrames += chunk / (2L * channels);
                                    offset += chunk;
                                }
                            }
                        }
                        decoder.releaseOutputBuffer(outIdx, false);
                        if ((decInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            decDone = true;
                            int encInIdx = encoder.dequeueInputBuffer(10_000);
                            if (encInIdx >= 0) {
                                long ptsUs = (totalOutFrames * 1_000_000L) / sampleRate;
                                encoder.queueInputBuffer(encInIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            }
                        }
                    }
                }

                while (true) {
                    int encOutIdx = encoder.dequeueOutputBuffer(encInfo, decDone ? 10_000 : 0);
                    if (encOutIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        break;
                    } else if (encOutIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        result.outputFormat = encoder.getOutputFormat();
                    } else if (encOutIdx >= 0) {
                        ByteBuffer outBuf = encoder.getOutputBuffer(encOutIdx);
                        if ((encInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && encInfo.size > 0 && outBuf != null) {
                            byte[] pkt = new byte[encInfo.size];
                            outBuf.position(encInfo.offset);
                            outBuf.limit(encInfo.offset + encInfo.size);
                            outBuf.get(pkt);
                            MediaCodec.BufferInfo copyInfo = new MediaCodec.BufferInfo();
                            copyInfo.set(0, pkt.length, encInfo.presentationTimeUs, encInfo.flags);
                            result.packets.add(pkt);
                            result.infos.add(copyInfo);
                        }
                        encoder.releaseOutputBuffer(encOutIdx, false);
                        if ((encInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            encDone = true;
                            break;
                        }
                    }
                }
            }
            extractor.unselectTrack(trackIdx);
            return result.outputFormat != null ? result : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (decoder != null) {
                try { decoder.stop(); } catch (Exception ignored) {}
                try { decoder.release(); } catch (Exception ignored) {}
            }
            if (encoder != null) {
                try { encoder.stop(); } catch (Exception ignored) {}
                try { encoder.release(); } catch (Exception ignored) {}
            }
        }
    }

    private static SpeedAudioResult mixExtraAudioToAac(Context context,
                                                        MediaExtractor videoAudioExtractor,
                                                        int videoAudioTrackIdx,
                                                        MediaFormat srcAudioFormat,
                                                        long startUs,
                                                        long endUs,
                                                        float speed,
                                                        Uri extraAudioUri,
                                                        boolean useDefaultAudio,
                                                        float originalVol,
                                                        float extraVol) {
        try {
            int targetRate = (srcAudioFormat != null && srcAudioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE))
                    ? srcAudioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int targetChannels = (srcAudioFormat != null && srcAudioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT))
                    ? srcAudioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;

            long outDurationUs = Math.max(200_000L, Math.round((endUs - startUs) / speed));
            int outFrames = (int) ((outDurationUs * targetRate) / 1_000_000L);
            short[] mixedPcm = new short[outFrames * targetChannels];

            if (originalVol > 0.01f && srcAudioFormat != null && videoAudioTrackIdx >= 0) {
                DecodedPcm orig = decodeExtractorRangeToPcm(
                        videoAudioExtractor, videoAudioTrackIdx, srcAudioFormat, startUs, endUs);
                if (orig != null && orig.samples.length > 0) {
                    int origFrames = orig.samples.length / orig.channels;
                    for (int f = 0; f < outFrames; f++) {
                        int srcF = Math.min(origFrames - 1, Math.round(f * speed * orig.sampleRate / (float) targetRate));
                        for (int c = 0; c < targetChannels; c++) {
                            int srcC = Math.min(orig.channels - 1, c);
                            int s = Math.round(orig.samples[srcF * orig.channels + srcC] * originalVol);
                            mixedPcm[f * targetChannels + c] = (short) Math.max(-32768, Math.min(32767, s));
                        }
                    }
                }
            }

            if (extraAudioUri != null && extraVol > 0.01f) {
                DecodedPcm extra = decodeUriAudioToPcm(context, extraAudioUri);
                if (extra != null && extra.samples.length > 0) {
                    int extraFrames = extra.samples.length / extra.channels;
                    for (int f = 0; f < outFrames; f++) {
                        long srcPos = Math.round(f * (double) extra.sampleRate / targetRate);
                        int srcF = (int) (srcPos % extraFrames);
                        for (int c = 0; c < targetChannels; c++) {
                            int srcC = Math.min(extra.channels - 1, c);
                            int add = Math.round(extra.samples[srcF * extra.channels + srcC] * extraVol);
                            int sum = mixedPcm[f * targetChannels + c] + add;
                            mixedPcm[f * targetChannels + c] = (short) Math.max(-32768, Math.min(32767, sum));
                        }
                    }
                }
            } else if (useDefaultAudio && extraVol > 0.01f) {
                short[] defaultPcm = DefaultAudioGenerator.generateAmbientLoop(
                        outFrames, targetRate, targetChannels, extraVol);
                for (int i = 0; i < mixedPcm.length && i < defaultPcm.length; i++) {
                    int sum = mixedPcm[i] + defaultPcm[i];
                    mixedPcm[i] = (short) Math.max(-32768, Math.min(32767, sum));
                }
            }

            return encodePcmToAac(mixedPcm, targetRate, targetChannels);
        } catch (Exception e) {
            return null;
        }
    }

    private static Bitmap buildDefaultWatermarkBitmap(String text, int videoWidth) {
        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(Math.max(22f, videoWidth * 0.032f));
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));

        float textW = textPaint.measureText(text);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float textH = fm.descent - fm.ascent;
        int padH = 18;
        int padV = 10;
        int bmpW = Math.max(64, Math.round(textW + padH * 2));
        int bmpH = Math.max(32, Math.round(textH + padV * 2));

        Bitmap bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        bgPaint.setColor(0x88000000);
        canvas.drawRoundRect(new RectF(0, 0, bmpW, bmpH), 14f, 14f, bgPaint);
        canvas.drawText(text, padH, padV - fm.ascent, textPaint);
        return bmp;
    }

    private static final class DecodedPcm {
        final short[] samples;
        final int sampleRate;
        final int channels;

        DecodedPcm(short[] samples, int sampleRate, int channels) {
            this.samples = samples;
            this.sampleRate = sampleRate;
            this.channels = channels;
        }
    }

    private static DecodedPcm decodeUriAudioToPcm(Context context, Uri audioUri) {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(context, audioUri, null);
            int trackIdx = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    trackIdx = i;
                    fmt = f;
                    break;
                }
            }
            if (trackIdx < 0 || fmt == null) {
                return null;
            }
            return decodeExtractorRangeToPcm(extractor, trackIdx, fmt, 0L, Long.MAX_VALUE);
        } catch (Exception e) {
            return null;
        } finally {
            try { extractor.release(); } catch (Exception ignored) {}
        }
    }

    private static DecodedPcm decodeExtractorRangeToPcm(MediaExtractor extractor, int trackIdx,
                                                        MediaFormat srcFormat, long startUs, long endUs) {
        MediaCodec decoder = null;
        try {
            String mime = srcFormat.getString(MediaFormat.KEY_MIME);
            if (mime == null) return null;
            int sampleRate = srcFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? srcFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = srcFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? srcFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;

            decoder = MediaCodec.createDecoderByType(mime);
            decoder.configure(srcFormat, null, null, 0);
            decoder.start();

            extractor.selectTrack(trackIdx);
            if (startUs > 0) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            }

            ByteArrayOutputStream pcmOut = new ByteArrayOutputStream();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inDone = false;
            boolean outDone = false;
            int maxBytes = sampleRate * channels * 2 * 180; // cap at 3 minutes to stay memory-safe

            while (!outDone && pcmOut.size() < maxBytes) {
                if (!inDone) {
                    int inIdx = decoder.dequeueInputBuffer(5_000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = decoder.getInputBuffer(inIdx);
                        int sz = extractor.readSampleData(inBuf, 0);
                        long pts = extractor.getSampleTime();
                        if (sz < 0 || pts >= endUs) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, sz, pts, 0);
                            extractor.advance();
                        }
                    }
                }
                int outIdx = decoder.dequeueOutputBuffer(info, 5_000);
                if (outIdx >= 0) {
                    ByteBuffer buf = decoder.getOutputBuffer(outIdx);
                    if (info.size > 0 && buf != null && info.presentationTimeUs >= startUs) {
                        buf.position(info.offset);
                        buf.limit(info.offset + info.size);
                        byte[] chunk = new byte[info.size];
                        buf.get(chunk);
                        pcmOut.write(chunk);
                    }
                    decoder.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outDone = true;
                    }
                }
            }
            extractor.unselectTrack(trackIdx);

            byte[] bytes = pcmOut.toByteArray();
            short[] samples = new short[bytes.length / 2];
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples);
            return new DecodedPcm(samples, sampleRate, channels);
        } catch (Exception e) {
            return null;
        } finally {
            if (decoder != null) {
                try { decoder.stop(); } catch (Exception ignored) {}
                try { decoder.release(); } catch (Exception ignored) {}
            }
        }
    }

    private static SpeedAudioResult encodePcmToAac(short[] samples, int sampleRate, int channels) {
        SpeedAudioResult result = new SpeedAudioResult();
        MediaCodec encoder = null;
        try {
            MediaFormat encFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels);
            encFormat.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            encFormat.setInteger(MediaFormat.KEY_BIT_RATE, 128_000);
            encFormat.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024);

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            encoder.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoder.start();

            byte[] pcmBytes = new byte[samples.length * 2];
            ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples);

            int offset = 0;
            long totalFramesOut = 0;
            boolean inDone = false;
            boolean outDone = false;
            MediaCodec.BufferInfo encInfo = new MediaCodec.BufferInfo();

            while (!outDone) {
                if (!inDone) {
                    int inIdx = encoder.dequeueInputBuffer(5_000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = encoder.getInputBuffer(inIdx);
                        inBuf.clear();
                        if (offset >= pcmBytes.length) {
                            long ptsUs = (totalFramesOut * 1_000_000L) / sampleRate;
                            encoder.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            int chunk = Math.min(inBuf.remaining(), pcmBytes.length - offset);
                            chunk = (chunk / (2 * channels)) * (2 * channels);
                            if (chunk <= 0) {
                                long ptsUs = (totalFramesOut * 1_000_000L) / sampleRate;
                                encoder.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inDone = true;
                            } else {
                                inBuf.put(pcmBytes, offset, chunk);
                                long ptsUs = (totalFramesOut * 1_000_000L) / sampleRate;
                                offset += chunk;
                                totalFramesOut += chunk / (2L * channels);
                                encoder.queueInputBuffer(inIdx, 0, chunk, ptsUs, 0);
                            }
                        }
                    }
                }
                int outIdx = encoder.dequeueOutputBuffer(encInfo, 5_000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    result.outputFormat = encoder.getOutputFormat();
                } else if (outIdx >= 0) {
                    ByteBuffer outBuf = encoder.getOutputBuffer(outIdx);
                    if ((encInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && encInfo.size > 0 && outBuf != null) {
                        byte[] pkt = new byte[encInfo.size];
                        outBuf.position(encInfo.offset);
                        outBuf.limit(encInfo.offset + encInfo.size);
                        outBuf.get(pkt);
                        MediaCodec.BufferInfo copy = new MediaCodec.BufferInfo();
                        copy.set(0, pkt.length, encInfo.presentationTimeUs, encInfo.flags);
                        result.packets.add(pkt);
                        result.infos.add(copy);
                    }
                    encoder.releaseOutputBuffer(outIdx, false);
                    if ((encInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outDone = true;
                    }
                }
            }
            return result.outputFormat != null ? result : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (encoder != null) {
                try { encoder.stop(); } catch (Exception ignored) {}
                try { encoder.release(); } catch (Exception ignored) {}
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
