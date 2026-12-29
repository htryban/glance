package com.trydent.glance;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** One line of text. When it is too long for its room it can run past: rest, slide by once, rest again. */
final class Ticker extends View {
    private static final float SPEED = 76, GAP = 36; // dp a second, dp
    private static final long REST = 1100;
    private final TextPaint paint;
    private final Paint fade = new Paint();
    private final float dp;
    private final String text;
    private ValueAnimator run;
    private float offset;

    Ticker(Context c, String text, TextPaint paint) {
        super(c);
        this.text = text;
        this.paint = paint;
        dp = c.getResources().getDisplayMetrics().density;
        fade.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    int natural() { return (int) Math.ceil(paint.measureText(text)) + 1; }

    /** @param times how often, or ValueAnimator.INFINITE */
    void run(int times) {
        stop();
        if (getWidth() == 0 || natural() <= getWidth() || !ValueAnimator.areAnimatorsEnabled()) return;
        float far = natural() + GAP * dp;
        long move = Math.round(far / (SPEED * dp) * 1000), all = REST + move;
        run = ValueAnimator.ofFloat(0, 1).setDuration(all);
        run.setInterpolator(new LinearInterpolator());
        run.setRepeatCount(times == ValueAnimator.INFINITE ? times : times - 1);
        run.addUpdateListener(a -> {
            float now = Math.max(0, ((float) a.getAnimatedValue() * all - REST) / move) * far;
            if (now == offset) return; // resting: nothing to draw
            offset = now;
            invalidate();
        });
        run.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                if (run != a) return;
                run = null;
                offset = 0;
                invalidate();
            }
        });
        run.start();
        invalidate();
    }

    void stop() {
        ValueAnimator a = run;
        run = null;
        if (a != null) a.cancel();
        offset = 0;
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        float in = Math.min(0.2f, 10 * dp / Math.max(1, w)), out = Math.min(0.2f, 14 * dp / Math.max(1, w));
        fade.setShader(new LinearGradient(0, 0, w, 0, new int[] {0, 0xff000000, 0xff000000, 0}, new float[] {0, in, 1 - out, 1}, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas c) {
        Paint.FontMetrics m = paint.getFontMetrics();
        float y = (getHeight() - m.descent + m.ascent) / 2 - m.ascent;
        if (run == null) {
            c.drawText(TextUtils.ellipsize(text, paint, getWidth(), TextUtils.TruncateAt.END).toString(), 0, y, paint);
            return;
        }
        int s = c.saveLayer(0, 0, getWidth(), getHeight(), null);
        c.drawText(text, -offset, y, paint);
        c.drawText(text, -offset + natural() + GAP * dp, y, paint);
        if (offset == 0) { // at rest the first letter stays whole
            c.save();
            c.clipRect(getWidth() / 2f, 0, getWidth(), getHeight());
            c.drawPaint(fade);
            c.restore();
        } else {
            c.drawPaint(fade);
        }
        c.restoreToCount(s);
    }
}
