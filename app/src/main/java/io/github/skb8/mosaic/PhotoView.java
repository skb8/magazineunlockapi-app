package io.github.skb8.mosaic;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.ImageView;

final class PhotoView extends ImageView {
    interface Navigator { void move(int offset); }

    private final Matrix imageTransform = new Matrix();
    private final GestureDetector gestures;
    private final ScaleGestureDetector pinch;
    private final Navigator navigator;
    private final Runnable reveal;
    private Bitmap photo;
    private float zoom = 1f;
    private float panX;
    private float panY;
    private boolean multiTouch;
    private boolean startedUnzoomed;
    private float startX;
    private float startY;

    PhotoView(Context context, Navigator navigator, Runnable reveal) {
        super(context);
        this.navigator = navigator;
        this.reveal = reveal;
        setScaleType(ScaleType.MATRIX);
        setClickable(true);
        pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                zoomAt(zoom * detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) { return true; }

            @Override public boolean onDoubleTap(MotionEvent event) {
                zoomAt(zoom > 1.05f ? 1f : 2.5f, event.getX(), event.getY());
                return true;
            }

            @Override public boolean onSingleTapConfirmed(MotionEvent event) {
                return performClick();
            }

            @Override public boolean onScroll(MotionEvent start, MotionEvent end, float dx, float dy) {
                if (zoom > 1f && !multiTouch) {
                    panX -= dx;
                    panY -= dy;
                    transform();
                }
                return true;
            }

        });
    }

    void show(Bitmap bitmap) {
        photo = bitmap;
        zoom = 1f;
        panX = panY = 0f;
        setImageBitmap(bitmap);
        transform();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        transform();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            multiTouch = false;
            startedUnzoomed = zoom <= 1.05f;
            startX = event.getX();
            startY = event.getY();
        }
        if (event.getPointerCount() > 1) multiTouch = true;
        pinch.onTouchEvent(event);
        gestures.onTouchEvent(event);
        if (action == MotionEvent.ACTION_UP && startedUnzoomed && !multiTouch && zoom <= 1.05f) {
            float dx = event.getX() - startX;
            float dy = event.getY() - startY;
            float threshold = 54 * getResources().getDisplayMetrics().density;
            if (Math.abs(dx) > threshold && Math.abs(dx) > 1.25f * Math.abs(dy)) {
                navigator.move(dx < 0 ? 1 : -1);
            } else if (dy > threshold && dy > 1.25f * Math.abs(dx)) {
                reveal.run();
            }
        }
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }

    private void zoomAt(float requested, float x, float y) {
        if (photo == null) return;
        float next = Math.max(1f, Math.min(4f, requested));
        float factor = next / zoom;
        panX = (panX - x + getWidth() / 2f) * factor + x - getWidth() / 2f;
        panY = (panY - y + getHeight() / 2f) * factor + y - getHeight() / 2f;
        zoom = next;
        transform();
    }

    private void transform() {
        if (photo == null || getWidth() == 0 || getHeight() == 0) return;
        float width = photo.getWidth();
        float height = photo.getHeight();
        float scale = zoom * Math.min(getWidth() / width, getHeight() / height);
        float halfOverflowX = Math.max(0f, (width * scale - getWidth()) / 2f);
        float halfOverflowY = Math.max(0f, (height * scale - getHeight()) / 2f);
        panX = Math.max(-halfOverflowX, Math.min(halfOverflowX, panX));
        panY = Math.max(-halfOverflowY, Math.min(halfOverflowY, panY));
        imageTransform.setScale(scale, scale);
        imageTransform.postTranslate((getWidth() - width * scale) / 2f + panX,
                (getHeight() - height * scale) / 2f + panY);
        setImageMatrix(imageTransform);
    }
}
