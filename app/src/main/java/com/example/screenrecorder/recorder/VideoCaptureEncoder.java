package com.example.screenrecorder.recorder;

import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;

import com.example.screenrecorder.settings.WatermarkSettings;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Captures the device screen via {@link MediaProjection} into an OpenGL {@link SurfaceTexture},
 * composites the custom watermark via {@link WatermarkRenderer}, and encodes to H.264 MP4.
 */
public class VideoCaptureEncoder {

    private static final String TAG = "VideoCaptureEncoder";
    private static final int EGL_RECORDABLE_ANDROID = 0x3142;

    private final int width;
    private final int height;
    private final int densityDpi;
    private final int fps;
    private final int bitrate;
    private final MediaProjection mediaProjection;
    private final MediaMuxerWrapper muxerWrapper;
    private final WatermarkSettings settings;
    private final long startTimeNs;

    private MediaCodec encoder;
    private Surface encoderInputSurface;
    private VirtualDisplay virtualDisplay;

    private HandlerThread glThread;
    private Handler glHandler;
    private Thread drainThread;

    private EGLDisplay eglDisplay = EGL14.EGL_NO_DISPLAY;
    private EGLContext eglContext = EGL14.EGL_NO_CONTEXT;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;

    private WatermarkRenderer renderer;
    private SurfaceTexture surfaceTexture;
    private Surface virtualDisplaySurface;
    private final float[] texMatrix = new float[16];

    public interface ScreenshotCallback {
        void onScreenshotCaptured(Bitmap bitmap);
    }

    private volatile boolean running = false;
    private volatile boolean paused = false;
    private volatile boolean frameAvailable = false;
    private volatile ScreenshotCallback pendingScreenshotCallback;
    private long pauseStartNs = 0L;
    private long totalPausedNs = 0L;
    private int videoTrackIndex = -1;

    public VideoCaptureEncoder(int width, int height, int densityDpi, int fps, int bitrate,
                               MediaProjection mediaProjection, MediaMuxerWrapper muxerWrapper,
                               WatermarkSettings settings, long startTimeNs) {
        this.width = align16(width);
        this.height = align16(height);
        this.densityDpi = densityDpi;
        this.fps = fps;
        this.bitrate = bitrate;
        this.mediaProjection = mediaProjection;
        this.muxerWrapper = muxerWrapper;
        this.settings = settings;
        this.startTimeNs = startTimeNs;
    }

    private static int align16(int value) {
        return Math.max(16, (value / 16) * 16);
    }

    public void start() throws IOException {
        MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);

        encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        encoderInputSurface = encoder.createInputSurface();
        encoder.start();

        running = true;

        CountDownLatch glReadyLatch = new CountDownLatch(1);
        glThread = new HandlerThread("GlWatermarkThread");
        glThread.start();
        glHandler = new Handler(glThread.getLooper());
        glHandler.post(() -> {
            initGlAndVirtualDisplay();
            glReadyLatch.countDown();
            scheduleNextRenderTick();
        });

        try {
            glReadyLatch.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        drainThread = new Thread(this::drainEncoderLoop, "VideoDrainThread");
        drainThread.start();
    }

    private void initGlAndVirtualDisplay() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2];
        EGL14.eglInitialize(eglDisplay, version, 0, version, 1);

        int[] attribList = {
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
        EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, configs.length, numConfigs, 0);

        int[] contextAttribs = {
                EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
                EGL14.EGL_NONE
        };
        eglContext = EGL14.eglCreateContext(eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT, contextAttribs, 0);

        int[] surfaceAttribs = {EGL14.EGL_NONE};
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, configs[0], encoderInputSurface, surfaceAttribs, 0);
        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext);

        renderer = new WatermarkRenderer();
        int oesTexId = renderer.init(width, height, settings);

        surfaceTexture = new SurfaceTexture(oesTexId);
        surfaceTexture.setDefaultBufferSize(width, height);
        surfaceTexture.setOnFrameAvailableListener(st -> frameAvailable = true, glHandler);

        virtualDisplaySurface = new Surface(surfaceTexture);
        virtualDisplay = mediaProjection.createVirtualDisplay(
                "ScreenRecorderVD",
                width, height, densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                virtualDisplaySurface, null, null
        );
        Log.d(TAG, "VirtualDisplay + GL Watermark initialized: " + width + "x" + height);
    }

    private void scheduleNextRenderTick() {
        if (!running) {
            return;
        }
        renderFrame();
        long delayMs = Math.max(16L, 1000L / fps);
        glHandler.postDelayed(this::scheduleNextRenderTick, delayMs);
    }

    public void requestKeyFrame() {
        if (encoder != null && running) {
            try {
                android.os.Bundle params = new android.os.Bundle();
                params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                encoder.setParameters(params);
            } catch (Exception ignored) {
            }
        }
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

    public void captureScreenshot(ScreenshotCallback callback) {
        pendingScreenshotCallback = callback;
    }

    private void renderFrame() {
        if (!running || eglDisplay == EGL14.EGL_NO_DISPLAY) {
            return;
        }
        try {
            if (frameAvailable) {
                surfaceTexture.updateTexImage();
                surfaceTexture.getTransformMatrix(texMatrix);
                frameAvailable = false;
            }
            ScreenshotCallback screenshotCb = pendingScreenshotCallback;
            if (paused && screenshotCb == null) {
                return;
            }
            renderer.drawFrame(texMatrix, width, height);
            if (screenshotCb != null) {
                pendingScreenshotCallback = null;
                Bitmap bmp = readGlFrameBitmap();
                screenshotCb.onScreenshotCaptured(bmp);
            }
            if (paused) {
                return;
            }
            long ptsNs = Math.max(0L, System.nanoTime() - startTimeNs - totalPausedNs);
            EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, ptsNs);
            EGL14.eglSwapBuffers(eglDisplay, eglSurface);
        } catch (Exception e) {
            Log.e(TAG, "Error rendering frame", e);
        }
    }

    private Bitmap readGlFrameBitmap() {
        ByteBuffer buf = ByteBuffer.allocateDirect(width * height * 4);
        buf.order(ByteOrder.LITTLE_ENDIAN);
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf);
        buf.rewind();

        IntBuffer intBuf = buf.asIntBuffer();
        int[] raw = new int[width * height];
        intBuf.get(raw);

        int[] flipped = new int[width * height];
        for (int y = 0; y < height; y++) {
            int srcRow = y * width;
            int dstRow = (height - 1 - y) * width;
            for (int x = 0; x < width; x++) {
                int pixel = raw[srcRow + x];
                int r = pixel & 0xFF;
                int g = (pixel >> 8) & 0xFF;
                int b = (pixel >> 16) & 0xFF;
                int a = (pixel >> 24) & 0xFF;
                flipped[dstRow + x] = (a << 24) | (r << 16) | (g << 8) | b;
            }
        }
        return Bitmap.createBitmap(flipped, width, height, Bitmap.Config.ARGB_8888);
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
                    // Keep waiting briefly for EOS after signalEndOfInputStream
                    continue;
                }
            } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat newFormat = encoder.getOutputFormat();
                videoTrackIndex = muxerWrapper.addTrack(newFormat, true);
                muxerWrapper.waitForStart(5000);
            } else if (outputIndex >= 0) {
                ByteBuffer encodedData = encoder.getOutputBuffer(outputIndex);
                if (encodedData != null) {
                    if ((bufferInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        bufferInfo.size = 0;
                    }
                    if (bufferInfo.size > 0 && muxerWrapper.isStarted() && videoTrackIndex >= 0) {
                        encodedData.position(bufferInfo.offset);
                        encodedData.limit(bufferInfo.offset + bufferInfo.size);
                        muxerWrapper.writeSampleData(videoTrackIndex, encodedData, bufferInfo);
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
        if (glHandler != null) {
            CountDownLatch releaseLatch = new CountDownLatch(1);
            glHandler.post(() -> {
                releaseGl();
                releaseLatch.countDown();
            });
            try {
                releaseLatch.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (glThread != null) {
            glThread.quitSafely();
        }
        if (encoder != null) {
            try {
                encoder.signalEndOfInputStream();
            } catch (Exception e) {
                Log.w(TAG, "signalEndOfInputStream failed", e);
            }
        }
        if (drainThread != null) {
            try {
                drainThread.join(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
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
        if (encoderInputSurface != null) {
            encoderInputSurface.release();
            encoderInputSurface = null;
        }
    }

    private void releaseGl() {
        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        if (virtualDisplaySurface != null) {
            virtualDisplaySurface.release();
            virtualDisplaySurface = null;
        }
        if (surfaceTexture != null) {
            surfaceTexture.release();
            surfaceTexture = null;
        }
        if (renderer != null) {
            renderer.release();
            renderer = null;
        }
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface);
                eglSurface = EGL14.EGL_NO_SURFACE;
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext);
                eglContext = EGL14.EGL_NO_CONTEXT;
            }
            EGL14.eglTerminate(eglDisplay);
            eglDisplay = EGL14.EGL_NO_DISPLAY;
        }
    }
}
