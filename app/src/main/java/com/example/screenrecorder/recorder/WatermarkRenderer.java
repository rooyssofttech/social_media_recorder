package com.example.screenrecorder.recorder;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.opengl.Matrix;

import com.example.screenrecorder.settings.WatermarkSettings;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * OpenGL ES 2.0 renderer that draws the virtual display OES texture and composites
 * a custom text watermark bitmap directly into each encoded video frame.
 */
public class WatermarkRenderer {

    private static final String OES_VERTEX_SHADER =
            "uniform mat4 uMVPMatrix;\n" +
            "uniform mat4 uTexMatrix;\n" +
            "attribute vec4 aPosition;\n" +
            "attribute vec4 aTextureCoord;\n" +
            "varying vec2 vTextureCoord;\n" +
            "void main() {\n" +
            "    gl_Position = uMVPMatrix * aPosition;\n" +
            "    vTextureCoord = (uTexMatrix * aTextureCoord).xy;\n" +
            "}\n";

    private static final String OES_FRAGMENT_SHADER =
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float;\n" +
            "varying vec2 vTextureCoord;\n" +
            "uniform samplerExternalOES sTexture;\n" +
            "uniform float uTransformEnabled;\n" +
            "void main() {\n" +
            "    vec4 c = texture2D(sTexture, vTextureCoord);\n" +
            "    if (uTransformEnabled > 0.5) {\n" +
            "        // Subtle color/contrast/warmth transform\n" +
            "        vec3 rgb = (c.rgb - 0.5) * 1.06 + 0.5;\n" +
            "        rgb.r = min(1.0, rgb.r * 1.03);\n" +
            "        rgb.b = rgb.b * 0.97;\n" +
            "        c = vec4(clamp(rgb, 0.0, 1.0), c.a);\n" +
            "    }\n" +
            "    gl_FragColor = c;\n" +
            "}\n";

    private static final String WATERMARK_VERTEX_SHADER =
            "attribute vec4 aPosition;\n" +
            "attribute vec2 aTextureCoord;\n" +
            "varying vec2 vTextureCoord;\n" +
            "void main() {\n" +
            "    gl_Position = aPosition;\n" +
            "    vTextureCoord = aTextureCoord;\n" +
            "}\n";

    private static final String WATERMARK_FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "varying vec2 vTextureCoord;\n" +
            "uniform sampler2D sTexture;\n" +
            "void main() {\n" +
            "    gl_FragColor = texture2D(sTexture, vTextureCoord);\n" +
            "}\n";

    private static final float[] FULL_QUAD_VERTICES = {
            -1.0f, -1.0f,
             1.0f, -1.0f,
            -1.0f,  1.0f,
             1.0f,  1.0f
    };

    private static final float[] OES_TEX_COORDS = {
            0.0f, 0.0f,
            1.0f, 0.0f,
            0.0f, 1.0f,
            1.0f, 1.0f
    };

    private static final float[] WATERMARK_TEX_COORDS = {
            0.0f, 1.0f,
            1.0f, 1.0f,
            0.0f, 0.0f,
            1.0f, 0.0f
    };

    private final FloatBuffer fullQuadBuffer;
    private final FloatBuffer oesTexBuffer;
    private final FloatBuffer watermarkTexBuffer;
    private FloatBuffer watermarkQuadBuffer;

    private final float[] mvpMatrix = new float[16];

    private int oesProgram;
    private int oesPositionHandle;
    private int oesTexCoordHandle;
    private int oesMvpHandle;
    private int oesTexMatrixHandle;
    private int oesTransformHandle;
    private int oesTextureId;
    private boolean creatorTransformEnabled = false;

    private int wmProgram;
    private int wmPositionHandle;
    private int wmTexCoordHandle;
    private int wmSamplerHandle;
    private int wmTextureId = 0;

    private boolean watermarkEnabled = false;

    public WatermarkRenderer() {
        fullQuadBuffer = createFloatBuffer(FULL_QUAD_VERTICES);
        oesTexBuffer = createFloatBuffer(OES_TEX_COORDS);
        watermarkTexBuffer = createFloatBuffer(WATERMARK_TEX_COORDS);
        Matrix.setIdentityM(mvpMatrix, 0);
    }

    public int init(int videoWidth, int videoHeight, WatermarkSettings settings) {
        oesProgram = createProgram(OES_VERTEX_SHADER, OES_FRAGMENT_SHADER);
        oesPositionHandle = GLES20.glGetAttribLocation(oesProgram, "aPosition");
        oesTexCoordHandle = GLES20.glGetAttribLocation(oesProgram, "aTextureCoord");
        oesMvpHandle = GLES20.glGetUniformLocation(oesProgram, "uMVPMatrix");
        oesTexMatrixHandle = GLES20.glGetUniformLocation(oesProgram, "uTexMatrix");
        oesTransformHandle = GLES20.glGetUniformLocation(oesProgram, "uTransformEnabled");

        creatorTransformEnabled = settings.isCreatorTransformEnabled();
        boolean mirror = settings.isMirrorVideoEnabled();
        Matrix.setIdentityM(mvpMatrix, 0);
        float scaleX = (creatorTransformEnabled ? 1.04f : 1.0f) * (mirror ? -1.0f : 1.0f);
        float scaleY = creatorTransformEnabled ? 1.04f : 1.0f;
        Matrix.scaleM(mvpMatrix, 0, scaleX, scaleY, 1.0f);

        int[] textures = new int[1];
        GLES20.glGenTextures(1, textures, 0);
        oesTextureId = textures[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId);
        GLES20.glTexParameterf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameterf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);

        setupWatermark(videoWidth, videoHeight, settings);
        return oesTextureId;
    }

    private void setupWatermark(int videoWidth, int videoHeight, WatermarkSettings settings) {
        String text = settings.getWatermarkText();
        if (!settings.isWatermarkEnabled() || text.isEmpty()) {
            watermarkEnabled = false;
            return;
        }
        watermarkEnabled = true;

        wmProgram = createProgram(WATERMARK_VERTEX_SHADER, WATERMARK_FRAGMENT_SHADER);
        wmPositionHandle = GLES20.glGetAttribLocation(wmProgram, "aPosition");
        wmTexCoordHandle = GLES20.glGetAttribLocation(wmProgram, "aTextureCoord");
        wmSamplerHandle = GLES20.glGetUniformLocation(wmProgram, "sTexture");

        Bitmap bitmap = createWatermarkBitmap(videoWidth, videoHeight, settings);
        int[] textures = new int[1];
        GLES20.glGenTextures(1, textures, 0);
        wmTextureId = textures[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, wmTextureId);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0);

        float quadW = (bitmap.getWidth() / (float) videoWidth) * 2.0f;
        float quadH = (bitmap.getHeight() / (float) videoHeight) * 2.0f;
        float marginX = (24.0f / videoWidth) * 2.0f;
        float marginY = (24.0f / videoHeight) * 2.0f;

        float left, right, top, bottom;
        int pos = settings.getWatermarkPosition();
        switch (pos) {
            case WatermarkSettings.POS_TOP_LEFT:
                left = -1.0f + marginX;
                right = left + quadW;
                top = 1.0f - marginY;
                bottom = top - quadH;
                break;
            case WatermarkSettings.POS_TOP_RIGHT:
                right = 1.0f - marginX;
                left = right - quadW;
                top = 1.0f - marginY;
                bottom = top - quadH;
                break;
            case WatermarkSettings.POS_BOTTOM_LEFT:
                left = -1.0f + marginX;
                right = left + quadW;
                bottom = -1.0f + marginY;
                top = bottom + quadH;
                break;
            case WatermarkSettings.POS_CENTER:
                left = -quadW / 2.0f;
                right = quadW / 2.0f;
                top = quadH / 2.0f;
                bottom = -quadH / 2.0f;
                break;
            case WatermarkSettings.POS_BOTTOM_RIGHT:
            default:
                right = 1.0f - marginX;
                left = right - quadW;
                bottom = -1.0f + marginY;
                top = bottom + quadH;
                break;
        }

        float[] wmQuad = {
                left,  bottom,
                right, bottom,
                left,  top,
                right, top
        };
        watermarkQuadBuffer = createFloatBuffer(wmQuad);
        bitmap.recycle();
    }

    private Bitmap createWatermarkBitmap(int videoWidth, int videoHeight, WatermarkSettings settings) {
        String text = settings.getWatermarkText();
        float scaleFactor = Math.min(videoWidth, videoHeight) / 720.0f;
        float textSizePx = settings.getWatermarkSize() * 1.6f * Math.max(1.0f, scaleFactor);
        int alpha = Math.round((settings.getWatermarkOpacity() / 100.0f) * 255.0f);

        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setTextSize(textSizePx);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        int baseColor = settings.getWatermarkColor();
        textPaint.setColor(Color.argb(alpha, Color.red(baseColor),
                Color.green(baseColor), Color.blue(baseColor)));
        textPaint.setShadowLayer(4.0f, 2.0f, 2.0f, Color.argb(Math.round(alpha * 0.7f), 0, 0, 0));

        float padX = textSizePx * 0.65f;
        float padY = textSizePx * 0.35f;
        float textWidth = textPaint.measureText(text);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float textHeight = fm.descent - fm.ascent;

        int bmpW = Math.max(4, (int) Math.ceil(textWidth + padX * 2));
        int bmpH = Math.max(4, (int) Math.ceil(textHeight + padY * 2));
        bmpW = Math.min(bmpW, (int) (videoWidth * 0.9f));

        Bitmap bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);

        Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        bgPaint.setColor(Color.argb(Math.round(alpha * 0.42f), 0, 0, 0));
        float radius = bmpH * 0.28f;
        canvas.drawRoundRect(new RectF(0, 0, bmpW, bmpH), radius, radius, bgPaint);

        float baseline = padY - fm.ascent;
        canvas.drawText(text, padX, baseline, textPaint);
        return bitmap;
    }

    public void drawFrame(float[] texMatrix, int videoWidth, int videoHeight) {
        GLES20.glViewport(0, 0, videoWidth, videoHeight);
        GLES20.glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);

        // 1. Draw captured screen OES texture
        GLES20.glUseProgram(oesProgram);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId);

        GLES20.glEnableVertexAttribArray(oesPositionHandle);
        GLES20.glVertexAttribPointer(oesPositionHandle, 2, GLES20.GL_FLOAT, false, 0, fullQuadBuffer);

        GLES20.glEnableVertexAttribArray(oesTexCoordHandle);
        GLES20.glVertexAttribPointer(oesTexCoordHandle, 2, GLES20.GL_FLOAT, false, 0, oesTexBuffer);

        GLES20.glUniformMatrix4fv(oesMvpHandle, 1, false, mvpMatrix, 0);
        GLES20.glUniformMatrix4fv(oesTexMatrixHandle, 1, false, texMatrix, 0);
        GLES20.glUniform1f(oesTransformHandle, creatorTransformEnabled ? 1.0f : 0.0f);

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);

        GLES20.glDisableVertexAttribArray(oesPositionHandle);
        GLES20.glDisableVertexAttribArray(oesTexCoordHandle);

        // 2. Composite custom watermark bitmap if enabled
        if (watermarkEnabled && wmTextureId != 0 && watermarkQuadBuffer != null) {
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);

            GLES20.glUseProgram(wmProgram);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, wmTextureId);
            GLES20.glUniform1i(wmSamplerHandle, 1);

            GLES20.glEnableVertexAttribArray(wmPositionHandle);
            GLES20.glVertexAttribPointer(wmPositionHandle, 2, GLES20.GL_FLOAT, false, 0, watermarkQuadBuffer);

            GLES20.glEnableVertexAttribArray(wmTexCoordHandle);
            GLES20.glVertexAttribPointer(wmTexCoordHandle, 2, GLES20.GL_FLOAT, false, 0, watermarkTexBuffer);

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);

            GLES20.glDisableVertexAttribArray(wmPositionHandle);
            GLES20.glDisableVertexAttribArray(wmTexCoordHandle);
            GLES20.glDisable(GLES20.GL_BLEND);
        }
    }

    public void release() {
        if (oesTextureId != 0) {
            GLES20.glDeleteTextures(1, new int[]{oesTextureId}, 0);
            oesTextureId = 0;
        }
        if (wmTextureId != 0) {
            GLES20.glDeleteTextures(1, new int[]{wmTextureId}, 0);
            wmTextureId = 0;
        }
        if (oesProgram != 0) {
            GLES20.glDeleteProgram(oesProgram);
            oesProgram = 0;
        }
        if (wmProgram != 0) {
            GLES20.glDeleteProgram(wmProgram);
            wmProgram = 0;
        }
    }

    private static FloatBuffer createFloatBuffer(float[] data) {
        ByteBuffer bb = ByteBuffer.allocateDirect(data.length * 4);
        bb.order(ByteOrder.nativeOrder());
        FloatBuffer fb = bb.asFloatBuffer();
        fb.put(data);
        fb.position(0);
        return fb;
    }

    private static int createProgram(String vertexSource, String fragmentSource) {
        int vertexShader = loadShader(GLES20.GL_VERTEX_SHADER, vertexSource);
        int fragmentShader = loadShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource);
        int program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, vertexShader);
        GLES20.glAttachShader(program, fragmentShader);
        GLES20.glLinkProgram(program);
        GLES20.glDeleteShader(vertexShader);
        GLES20.glDeleteShader(fragmentShader);
        return program;
    }

    private static int loadShader(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        return shader;
    }
}
