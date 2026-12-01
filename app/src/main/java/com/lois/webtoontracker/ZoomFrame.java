package com.lois.webtoontracker;

import android.content.Context;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.FrameLayout;

/**
 * Cadre du lecteur : pincer ou double-taper pour zoomer (×1 à ×3), glisser pour se déplacer en largeur
 * quand on est zoomé, toucher une fois pour afficher ou masquer les barres. Le défilement vertical
 * reste celui de la liste qu'il contient.
 */
public class ZoomFrame extends FrameLayout {

    private static final float MAX = 3f;

    private final ScaleGestureDetector scaler;
    private final GestureDetector taps;
    private float scale = 1f;
    private boolean pinching;   // deux doigts posés : la liste ne reçoit plus rien jusqu'au relâchement
    private Runnable onTap;

    public ZoomFrame(Context ctx) {
        this(ctx, null);
    }

    public ZoomFrame(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        scaler = new ScaleGestureDetector(ctx, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                zoomAround(scale * d.getScaleFactor(), d.getFocusX(), false);
                return true;
            }
        });
        taps = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (onTap != null) onTap.run();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                zoomAround(scale > 1.05f ? 1f : 2f, e.getX(), true);
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (scale > 1f && !pinching) panBy(-dx);
                return false;
            }
        });
    }

    public void setOnTap(Runnable r) {
        onTap = r;
    }

    public float zoom() {
        return scale;
    }

    /** Retour à ×1 (nouveau chapitre). */
    public void reset() {
        View c = content();
        scale = 1f;
        if (c == null) return;
        c.animate().cancel();
        c.setScaleX(1f);
        c.setScaleY(1f);
        c.setTranslationX(0f);
    }

    private View content() {
        return getChildCount() > 0 ? getChildAt(0) : null;
    }

    /** Zoom en gardant immobile le point sous le doigt (horizontalement). */
    void zoomAround(float target, float focusX, boolean animate) {
        View c = content();
        if (c == null || getWidth() == 0) return;
        float s = Math.max(1f, Math.min(MAX, target));
        float cx = getWidth() / 2f;
        c.setPivotX(cx);
        c.setPivotY(getHeight() / 2f);
        float contentX = (focusX - cx - c.getTranslationX()) / scale;
        float tx = clamp(focusX - cx - contentX * s, s);
        scale = s;
        if (animate && Anim.on()) {
            c.animate().scaleX(s).scaleY(s).translationX(tx).setDuration(180).setInterpolator(Anim.EASE).start();
        } else {
            c.animate().cancel();
            c.setScaleX(s);
            c.setScaleY(s);
            c.setTranslationX(tx);
        }
    }

    private void panBy(float dx) {
        View c = content();
        if (c != null) c.setTranslationX(clamp(c.getTranslationX() + dx, scale));
    }

    private float clamp(float tx, float s) {
        float max = (s - 1f) * getWidth() / 2f;
        return Math.max(-max, Math.min(max, tx));
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        scaler.onTouchEvent(ev);
        taps.onTouchEvent(ev);
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_POINTER_DOWN && !pinching) {
            pinching = true;
            MotionEvent cancel = MotionEvent.obtain(ev);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
        }
        if (pinching) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) pinching = false;
            return true;
        }
        return super.dispatchTouchEvent(ev);
    }
}
