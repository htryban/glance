package com.trydent.glance;

import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.graphics.drawable.LayerDrawable;
import android.util.Log;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

/**
 * Blurs the wallpaper behind a view. Only a window can ask Android for that, not a widget, so it works in the launcher
 * (by the hook, which may use the hidden calls) and quietly does nothing elsewhere: the view then is only milky.
 */
final class Glass implements View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
    private static final float RADIUS = 20; // dp
    private static boolean told;
    private final View view;
    private final Drawable plain;
    private final float corner;
    private Drawable blur;
    private int alpha;

    /** The launcher paints a widget that is picked up into a still picture, where blur is an error that takes the widget down. */
    private static final class Live extends DrawableWrapper {
        Live(Drawable d) { super(d); }
        @Override public void draw(Canvas c) { if (c.isHardwareAccelerated()) super.draw(c); }
    }

    private Glass(View view, Drawable plain, float corner) {
        this.view = view;
        this.plain = plain;
        this.corner = corner;
    }

    /** Gives {@code v} the background {@code plain}, with the blur under it while on screen. */
    static void put(View v, Drawable plain, float corner) {
        v.setBackground(plain);
        Glass g = new Glass(v, plain, corner);
        v.addOnAttachStateChangeListener(g);
        if (v.isAttachedToWindow()) g.onViewAttachedToWindow(v);
    }

    @Override
    public void onViewAttachedToWindow(View v) {
        try {
            Object root = View.class.getMethod("getViewRootImpl").invoke(v);
            if (root == null) return;
            Drawable d = (Drawable) root.getClass().getMethod("createBackgroundBlurDrawable").invoke(root);
            d.getClass().getMethod("setBlurRadius", int.class).invoke(d, Math.round(RADIUS * v.getResources().getDisplayMetrics().density));
            d.getClass().getMethod("setCornerRadius", float.class).invoke(d, corner);
            blur = d;
            alpha = 255;
            v.setBackground(new LayerDrawable(new Drawable[] {new Live(d), plain}));
            v.getViewTreeObserver().addOnPreDrawListener(this);
            if (!told) Log.i("Glance", "glass on");
        } catch (ReflectiveOperationException | RuntimeException e) {
            blur = null;
            if (!told) Log.i("Glance", "no blur here: " + e);
        }
        told = true;
    }

    @Override
    public void onViewDetachedFromWindow(View v) {
        if (blur == null) return;
        v.getViewTreeObserver().removeOnPreDrawListener(this);
        blur.setVisible(false, false); // else the window keeps blurring this spot
        v.setBackground(plain);
        blur = null;
    }

    /** The blur lies behind the whole window and does not fade with the home screen by itself. */
    @Override
    public boolean onPreDraw() {
        if (blur == null) return true;
        float a = 1;
        for (View v = view; v != null; ) {
            a *= v.getVisibility() == View.VISIBLE ? v.getAlpha() : 0;
            ViewParent up = v.getParent();
            v = up instanceof View ? (View) up : null;
        }
        int now = Math.round(255 * a);
        if (now != alpha) {
            alpha = now;
            blur.setAlpha(now);
        }
        return true;
    }
}
