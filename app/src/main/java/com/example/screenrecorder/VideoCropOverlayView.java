package com.example.screenrecorder;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

/**
 * Interactive gesture-based crop overlay drawn over the video preview.
 * Users can drag corners/edges (crop bars) or drag inside the box to set
 * the exact crop region without needing to know pixel width/height.
 */
public class VideoCropOverlayView extends View {

    public interface OnCropChangedListener {
        void onCropChanged(float left, float top, float right, float bottom);
    }

    private static final float HANDLE_TOUCH_RADIUS_DP = 28f;
    private static final float MIN_CROP_SIZE_PX = 80f;

    private static final int MODE_NONE = 0;
    private static final int MODE_MOVE = 1;
    private static final int MODE_TOP_LEFT = 2;
    private static final int MODE_TOP_RIGHT = 3;
    private static final int MODE_BOTTOM_LEFT = 4;
    private static final int MODE_BOTTOM_RIGHT = 5;
    private static final int MODE_LEFT = 6;
    private static final int MODE_TOP = 7;
    private static final int MODE_RIGHT = 8;
    private static final int MODE_BOTTOM = 9;

    private final Paint scrimPaint = new Paint();
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    // Bounds of the actual video content inside this overlay view
    private final RectF videoBounds = new RectF();
    // Current crop rectangle in view coordinates
    private final RectF cropRect = new RectF();

    // Normalized crop [0..1] relative to videoBounds
    private float normLeft = 0f;
    private float normTop = 0f;
    private float normRight = 1f;
    private float normBottom = 1f;

    private float touchRadiusPx;
    private float cornerLenPx;
    private int dragMode = MODE_NONE;
    private float lastTouchX;
    private float lastTouchY;
    private boolean locked = false;

    private OnCropChangedListener listener;

    public VideoCropOverlayView(Context context) {
        super(context);
        init(context);
    }

    public VideoCropOverlayView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public VideoCropOverlayView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        touchRadiusPx = HANDLE_TOUCH_RADIUS_DP * density;
        cornerLenPx = 18f * density;

        scrimPaint.setColor(0x99000000);
        scrimPaint.setStyle(Paint.Style.FILL);

        borderPaint.setColor(Color.WHITE);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(2f * density);

        gridPaint.setColor(0x66FFFFFF);
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(1f * density);

        handlePaint.setColor(0xFF4FC3F7);
        handlePaint.setStyle(Paint.Style.STROKE);
        handlePaint.setStrokeWidth(4f * density);
        handlePaint.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setOnCropChangedListener(OnCropChangedListener listener) {
        this.listener = listener;
    }

    public void setLocked(boolean locked) {
        this.locked = locked;
        invalidate();
    }

    public void setVideoAspectRatio(int videoWidth, int videoHeight) {
        if (getWidth() == 0 || getHeight() == 0 || videoWidth <= 0 || videoHeight <= 0) {
            return;
        }
        float viewW = getWidth();
        float viewH = getHeight();
        float videoAspect = (float) videoWidth / videoHeight;
        float viewAspect = viewW / viewH;

        float dispW;
        float dispH;
        if (videoAspect > viewAspect) {
            dispW = viewW;
            dispH = viewW / videoAspect;
        } else {
            dispH = viewH;
            dispW = viewH * videoAspect;
        }
        float left = (viewW - dispW) / 2f;
        float top = (viewH - dispH) / 2f;
        videoBounds.set(left, top, left + dispW, top + dispH);
        applyNormalizedToCropRect();
        invalidate();
    }

    public void setNormalizedCrop(float left, float top, float right, float bottom) {
        normLeft = clamp(left, 0f, 0.9f);
        normTop = clamp(top, 0f, 0.9f);
        normRight = clamp(right, normLeft + 0.1f, 1f);
        normBottom = clamp(bottom, normTop + 0.1f, 1f);
        applyNormalizedToCropRect();
        invalidate();
        notifyListener();
    }

    public void resetCrop() {
        setNormalizedCrop(0f, 0f, 1f, 1f);
    }

    public float getNormLeft() {
        return normLeft;
    }

    public float getNormTop() {
        return normTop;
    }

    public float getNormRight() {
        return normRight;
    }

    public float getNormBottom() {
        return normBottom;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (videoBounds.isEmpty() && w > 0 && h > 0) {
            videoBounds.set(0, 0, w, h);
        }
        applyNormalizedToCropRect();
    }

    private void applyNormalizedToCropRect() {
        if (videoBounds.isEmpty()) {
            return;
        }
        cropRect.set(
                videoBounds.left + normLeft * videoBounds.width(),
                videoBounds.top + normTop * videoBounds.height(),
                videoBounds.left + normRight * videoBounds.width(),
                videoBounds.top + normBottom * videoBounds.height()
        );
    }

    private void updateNormalizedFromCropRect() {
        if (videoBounds.width() <= 0 || videoBounds.height() <= 0) {
            return;
        }
        normLeft = clamp((cropRect.left - videoBounds.left) / videoBounds.width(), 0f, 1f);
        normTop = clamp((cropRect.top - videoBounds.top) / videoBounds.height(), 0f, 1f);
        normRight = clamp((cropRect.right - videoBounds.left) / videoBounds.width(), 0f, 1f);
        normBottom = clamp((cropRect.bottom - videoBounds.top) / videoBounds.height(), 0f, 1f);
        notifyListener();
    }

    private void notifyListener() {
        if (listener != null) {
            listener.onCropChanged(normLeft, normTop, normRight, normBottom);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (cropRect.isEmpty()) {
            return;
        }

        float w = getWidth();
        float h = getHeight();

        // Dark scrim outside the crop box
        canvas.drawRect(0, 0, w, cropRect.top, scrimPaint);
        canvas.drawRect(0, cropRect.bottom, w, h, scrimPaint);
        canvas.drawRect(0, cropRect.top, cropRect.left, cropRect.bottom, scrimPaint);
        canvas.drawRect(cropRect.right, cropRect.top, w, cropRect.bottom, scrimPaint);

        // Rule-of-thirds grid
        float thirdW = cropRect.width() / 3f;
        float thirdH = cropRect.height() / 3f;
        canvas.drawLine(cropRect.left + thirdW, cropRect.top, cropRect.left + thirdW, cropRect.bottom, gridPaint);
        canvas.drawLine(cropRect.left + 2 * thirdW, cropRect.top, cropRect.left + 2 * thirdW, cropRect.bottom, gridPaint);
        canvas.drawLine(cropRect.left, cropRect.top + thirdH, cropRect.right, cropRect.top + thirdH, gridPaint);
        canvas.drawLine(cropRect.left, cropRect.top + 2 * thirdH, cropRect.right, cropRect.top + 2 * thirdH, gridPaint);

        // Crop border
        canvas.drawRect(cropRect, borderPaint);

        if (!locked) {
            // Corner crop bars
            float c = Math.min(cornerLenPx, Math.min(cropRect.width(), cropRect.height()) * 0.35f);
            // Top-left
            canvas.drawLine(cropRect.left, cropRect.top, cropRect.left + c, cropRect.top, handlePaint);
            canvas.drawLine(cropRect.left, cropRect.top, cropRect.left, cropRect.top + c, handlePaint);
            // Top-right
            canvas.drawLine(cropRect.right - c, cropRect.top, cropRect.right, cropRect.top, handlePaint);
            canvas.drawLine(cropRect.right, cropRect.top, cropRect.right, cropRect.top + c, handlePaint);
            // Bottom-left
            canvas.drawLine(cropRect.left, cropRect.bottom, cropRect.left + c, cropRect.bottom, handlePaint);
            canvas.drawLine(cropRect.left, cropRect.bottom - c, cropRect.left, cropRect.bottom, handlePaint);
            // Bottom-right
            canvas.drawLine(cropRect.right - c, cropRect.bottom, cropRect.right, cropRect.bottom, handlePaint);
            canvas.drawLine(cropRect.right, cropRect.bottom - c, cropRect.right, cropRect.bottom, handlePaint);

            // Edge mid-bar handles
            float midX = cropRect.centerX();
            float midY = cropRect.centerY();
            float bar = c * 0.6f;
            canvas.drawLine(midX - bar, cropRect.top, midX + bar, cropRect.top, handlePaint);
            canvas.drawLine(midX - bar, cropRect.bottom, midX + bar, cropRect.bottom, handlePaint);
            canvas.drawLine(cropRect.left, midY - bar, cropRect.left, midY + bar, handlePaint);
            canvas.drawLine(cropRect.right, midY - bar, cropRect.right, midY + bar, handlePaint);
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (locked || videoBounds.isEmpty()) {
            return false;
        }
        float x = event.getX();
        float y = event.getY();

        switch (event.getAction()) {
            case MotionEvent.ACTION_DOWN:
                dragMode = detectTouchMode(x, y);
                if (dragMode == MODE_NONE) {
                    return false;
                }
                lastTouchX = x;
                lastTouchY = y;
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;

            case MotionEvent.ACTION_MOVE:
                if (dragMode == MODE_NONE) {
                    return false;
                }
                float dx = x - lastTouchX;
                float dy = y - lastTouchY;
                applyDrag(dx, dy);
                lastTouchX = x;
                lastTouchY = y;
                updateNormalizedFromCropRect();
                invalidate();
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragMode = MODE_NONE;
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;

            default:
                return false;
        }
    }

    private int detectTouchMode(float x, float y) {
        boolean nearL = Math.abs(x - cropRect.left) <= touchRadiusPx;
        boolean nearR = Math.abs(x - cropRect.right) <= touchRadiusPx;
        boolean nearT = Math.abs(y - cropRect.top) <= touchRadiusPx;
        boolean nearB = Math.abs(y - cropRect.bottom) <= touchRadiusPx;

        if (nearL && nearT) return MODE_TOP_LEFT;
        if (nearR && nearT) return MODE_TOP_RIGHT;
        if (nearL && nearB) return MODE_BOTTOM_LEFT;
        if (nearR && nearB) return MODE_BOTTOM_RIGHT;

        boolean inVerticalRange = y >= cropRect.top - touchRadiusPx && y <= cropRect.bottom + touchRadiusPx;
        boolean inHorizontalRange = x >= cropRect.left - touchRadiusPx && x <= cropRect.right + touchRadiusPx;

        if (nearL && inVerticalRange) return MODE_LEFT;
        if (nearR && inVerticalRange) return MODE_RIGHT;
        if (nearT && inHorizontalRange) return MODE_TOP;
        if (nearB && inHorizontalRange) return MODE_BOTTOM;

        if (cropRect.contains(x, y)) return MODE_MOVE;
        return MODE_NONE;
    }

    private void applyDrag(float dx, float dy) {
        if (dragMode == MODE_MOVE) {
            float newLeft = clamp(cropRect.left + dx, videoBounds.left, videoBounds.right - cropRect.width());
            float newTop = clamp(cropRect.top + dy, videoBounds.top, videoBounds.bottom - cropRect.height());
            cropRect.offsetTo(newLeft, newTop);
            return;
        }

        if (dragMode == MODE_LEFT || dragMode == MODE_TOP_LEFT || dragMode == MODE_BOTTOM_LEFT) {
            cropRect.left = clamp(cropRect.left + dx, videoBounds.left, cropRect.right - MIN_CROP_SIZE_PX);
        }
        if (dragMode == MODE_RIGHT || dragMode == MODE_TOP_RIGHT || dragMode == MODE_BOTTOM_RIGHT) {
            cropRect.right = clamp(cropRect.right + dx, cropRect.left + MIN_CROP_SIZE_PX, videoBounds.right);
        }
        if (dragMode == MODE_TOP || dragMode == MODE_TOP_LEFT || dragMode == MODE_TOP_RIGHT) {
            cropRect.top = clamp(cropRect.top + dy, videoBounds.top, cropRect.bottom - MIN_CROP_SIZE_PX);
        }
        if (dragMode == MODE_BOTTOM || dragMode == MODE_BOTTOM_LEFT || dragMode == MODE_BOTTOM_RIGHT) {
            cropRect.bottom = clamp(cropRect.bottom + dy, cropRect.top + MIN_CROP_SIZE_PX, videoBounds.bottom);
        }
    }

    private static float clamp(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }
}
