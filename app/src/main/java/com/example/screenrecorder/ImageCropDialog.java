package com.example.screenrecorder;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.UUID;

/**
 * Interactive Crop & Resolution Fix dialog for large images.
 * Lets the user pan and pinch-zoom inside the locked output aspect ratio (9:16, 16:9, or 1:1)
 * and exports a fixed-resolution bitmap file ready for video encoding.
 */
public final class ImageCropDialog {

    public interface OnCroppedListener {
        void onCropped(@NonNull Uri croppedUri);
    }

    private ImageCropDialog() {
    }

    public static void show(@NonNull Context context,
                            @NonNull Uri sourceUri,
                            int targetWidth,
                            int targetHeight,
                            @NonNull OnCroppedListener listener) {
        Bitmap decoded = decodeDownsampled(context, sourceUri, 1600, 1600);
        if (decoded == null) {
            Toast.makeText(context, "Unable to open image for cropping", Toast.LENGTH_SHORT).show();
            return;
        }

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * context.getResources().getDisplayMetrics().density);
        container.setPadding(pad, pad / 2, pad, 0);

        TextView hint = new TextView(context);
        hint.setText("Drag & pinch to frame (" + targetWidth + "×" + targetHeight + ")");
        hint.setTextColor(ContextCompat.getColor(context, R.color.text_secondary));
        hint.setTextSize(13f);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, 0, 0, pad / 2);
        container.addView(hint);

        CropView cropView = new CropView(context, decoded, targetWidth, targetHeight);
        int viewHeight = (int) (340 * context.getResources().getDisplayMetrics().density);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, viewHeight
        );
        cropView.setLayoutParams(lp);
        container.addView(cropView);

        new AlertDialog.Builder(context)
                .setTitle(R.string.crop_fix_image_title)
                .setView(container)
                .setPositiveButton(R.string.apply_crop, (dialog, which) -> {
                    Bitmap result = cropView.renderCroppedBitmap();
                    File outFile = new File(context.getCacheDir(), "cropped_" + UUID.randomUUID() + ".jpg");
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        result.compress(Bitmap.CompressFormat.JPEG, 92, fos);
                        result.recycle();
                        decoded.recycle();
                        listener.onCropped(Uri.fromFile(outFile));
                    } catch (Exception e) {
                        result.recycle();
                        decoded.recycle();
                        Toast.makeText(context, "Failed to save cropped image", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(R.string.cancel, (dialog, which) -> decoded.recycle())
                .setOnCancelListener(dialog -> decoded.recycle())
                .show();
    }

    @Nullable
    private static Bitmap decodeDownsampled(@NonNull Context context, @NonNull Uri uri, int maxW, int maxH) {
        try (InputStream is1 = context.getContentResolver().openInputStream(uri)) {
            if (is1 == null) {
                return null;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(is1, null, opts);
            int sample = 1;
            while ((opts.outWidth / sample) > maxW * 2 || (opts.outHeight / sample) > maxH * 2) {
                sample *= 2;
            }
            try (InputStream is2 = context.getContentResolver().openInputStream(uri)) {
                if (is2 == null) {
                    return null;
                }
                opts.inJustDecodeBounds = false;
                opts.inSampleSize = sample;
                return BitmapFactory.decodeStream(is2, null, opts);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static final class CropView extends View {
        private final Bitmap bitmap;
        private final int targetW;
        private final int targetH;
        private final RectF cropRect = new RectF();
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dimPaint = new Paint();
        private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        private float scale = 1f;
        private float minScale = 1f;
        private float transX = 0f;
        private float transY = 0f;
        private float lastTouchX = 0f;
        private float lastTouchY = 0f;
        private boolean initialized = false;
        private final ScaleGestureDetector scaleDetector;

        CropView(Context context, Bitmap bitmap, int targetW, int targetH) {
            super(context);
            this.bitmap = bitmap;
            this.targetW = targetW;
            this.targetH = targetH;

            borderPaint.setColor(ContextCompat.getColor(context, R.color.accent_blue));
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(4f);

            dimPaint.setColor(0x99000000);

            scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(ScaleGestureDetector detector) {
                    float newScale = Math.max(minScale * 0.6f, Math.min(minScale * 5f, scale * detector.getScaleFactor()));
                    float factor = newScale / scale;
                    float fx = detector.getFocusX();
                    float fy = detector.getFocusY();
                    transX = fx - (fx - transX) * factor;
                    transY = fy - (fy - transY) * factor;
                    scale = newScale;
                    invalidate();
                    return true;
                }
            });
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            float aspect = (float) targetW / targetH;
            float maxW = w * 0.9f;
            float maxH = h * 0.9f;
            float boxW = maxW;
            float boxH = boxW / aspect;
            if (boxH > maxH) {
                boxH = maxH;
                boxW = boxH * aspect;
            }
            float left = (w - boxW) * 0.5f;
            float top = (h - boxH) * 0.5f;
            cropRect.set(left, top, left + boxW, top + boxH);

            if (!initialized) {
                initialized = true;
                minScale = Math.max(boxW / bitmap.getWidth(), boxH / bitmap.getHeight());
                scale = minScale;
                transX = cropRect.centerX() - (bitmap.getWidth() * scale) * 0.5f;
                transY = cropRect.centerY() - (bitmap.getHeight() * scale) * 0.5f;
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            scaleDetector.onTouchEvent(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastTouchX = event.getX();
                    lastTouchY = event.getY();
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!scaleDetector.isInProgress()) {
                        float dx = event.getX() - lastTouchX;
                        float dy = event.getY() - lastTouchY;
                        transX += dx;
                        transY += dy;
                        lastTouchX = event.getX();
                        lastTouchY = event.getY();
                        invalidate();
                    }
                    break;
            }
            return true;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.drawColor(Color.BLACK);

            Matrix m = new Matrix();
            m.postScale(scale, scale);
            m.postTranslate(transX, transY);
            canvas.drawBitmap(bitmap, m, bmpPaint);

            // Dim outside crop rect
            canvas.drawRect(0, 0, getWidth(), cropRect.top, dimPaint);
            canvas.drawRect(0, cropRect.bottom, getWidth(), getHeight(), dimPaint);
            canvas.drawRect(0, cropRect.top, cropRect.left, cropRect.bottom, dimPaint);
            canvas.drawRect(cropRect.right, cropRect.top, getWidth(), cropRect.bottom, dimPaint);

            canvas.drawRect(cropRect, borderPaint);
        }

        Bitmap renderCroppedBitmap() {
            Bitmap out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            canvas.drawColor(Color.BLACK);

            float outScale = targetW / cropRect.width();
            Matrix m = new Matrix();
            m.postScale(scale * outScale, scale * outScale);
            m.postTranslate((transX - cropRect.left) * outScale, (transY - cropRect.top) * outScale);
            canvas.drawBitmap(bitmap, m, bmpPaint);
            return out;
        }
    }
}
