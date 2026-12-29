package com.trydent.glance;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Looper;
import android.text.Editable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The live bar with the bubbles below it. A widget itself can't slide, stretch or tell a hold from a tap, so this runs in
 * the launcher (by the hook) and in the preview: it reads the contents from a hidden text of the widget and takes the
 * place of the plain bar. What a tap opens stays with the widget: hidden views hold it, and are clicked from here.
 */
final class Panel extends ViewGroup {
    /** Goes up when the contents change shape: a launcher still running an older version then leaves the plain bar. */
    static final int FORMAT = 1;
    private static final String TAG = "Glance", PKG = "com.trydent.glance";
    private static final long CLOSE = 10_000, HOLD = 450;

    private final TextView data;
    private final float density;
    private final int slop;
    private String shown = "", waiting;
    private JSONObject now;
    private float f = 1; // dp to px, with the user's text size
    private int ink, barH, chipH, gap;

    private FrameLayout bar, body;
    private final List<View> segments = new ArrayList<>();
    private final List<Chip> chips = new ArrayList<>();
    /** Which of date (0), weather (1) and the third place (2) is open, or -1; and how far the bar has grown, in px. */
    private int open = -1, target;
    private float grown;
    /** The bar is as wide as what is in it: closed, opened, and at this moment. */
    private int narrow, needs;
    private float wide;
    private Animator growing;
    private boolean touching;
    private final Runnable shut = () -> close(true), shutChip = () -> stretch(null);

    /** {@code data} is the hidden text; it may be filled now or later, and again with each redraw. */
    static void watch(TextView data) {
        data.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int n, int m) {}
            @Override public void onTextChanged(CharSequence s, int a, int n, int m) {}
            @Override public void afterTextChanged(Editable s) { take(data); }
        });
        if (data.getText().length() > 0) take(data);
    }

    private static void take(TextView data) {
        if (Looper.myLooper() != Looper.getMainLooper() || !(data.getParent() instanceof ViewGroup)) {
            data.post(() -> { if (data.getParent() instanceof ViewGroup) take(data); });
            return;
        }
        ViewGroup root = (ViewGroup) data.getParent();
        Panel p = null;
        for (int i = 0; i < root.getChildCount(); i++) if (root.getChildAt(i) instanceof Panel) p = (Panel) root.getChildAt(i);
        boolean good = false;
        try {
            String s = data.getText().toString();
            JSONObject o = s.isEmpty() ? null : new JSONObject(s);
            if (o != null && o.optInt("v") == FORMAT) {
                if (p == null) root.addView(p = new Panel(data), new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
                p.offer(s);
                good = true;
            }
        } catch (JSONException | RuntimeException e) {
            Log.w(TAG, "live bar failed, the plain one stays", e);
        }
        if (!good && p != null) root.removeView(p);
        for (String name : new String[] {"line", "cards"}) {
            View v = root.findViewById(id(data.getResources(), name, "id"));
            if (v != null) v.setVisibility(good ? GONE : VISIBLE);
        }
    }

    private static int id(Resources r, String name, String type) { return r.getIdentifier(name, type, PKG); }

    private Panel(TextView data) {
        super(data.getContext());
        this.data = data;
        density = getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        setClipChildren(false);
    }

    /** New contents wait while something is open or under a finger, so nothing jumps away. */
    private void offer(String s) throws JSONException {
        if (s.equals(shown)) {
            waiting = null;
            return;
        }
        if (busy()) {
            waiting = s;
            return;
        }
        waiting = null;
        now = new JSONObject(s);
        shown = s;
        if (getWidth() > 0) build();
    }

    private boolean busy() {
        if (!isShown()) return false;
        for (Chip k : chips) if (k.on && chips.size() > 1) return true;
        return open >= 0 || touching || growing != null;
    }

    private void settle() {
        if (waiting == null || busy()) return;
        try {
            offer(waiting);
        } catch (JSONException | RuntimeException e) {
            Log.w(TAG, "live bar not updated", e);
        }
    }

    // ---- Contents ----

    private int px(float dp) { return Math.round(dp * f); }

    private void build() {
        removeCallbacks(shut);
        removeCallbacks(shutChip);
        if (growing != null) growing.cancel();
        growing = null;
        String ticked = chips.size() == 1 ? chips.get(0).item.optString("title") : null;
        removeAllViews();
        segments.clear();
        chips.clear();
        open = -1;
        grown = 0;
        f = density * (float) now.optDouble("font", 1);
        ink = now.optBoolean("dark") ? 0xff1f1f1f : 0xffffffff;
        chipH = px(42);
        gap = px(9);
        JSONArray items = now.optJSONArray("items");
        JSONObject wx = now.optJSONObject("wx"), slot = items.optJSONObject(0);

        // The bar's text is as large as the width allows.
        String date = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEMMMd");
        TextPaint m = new TextPaint();
        m.setTypeface(Fonts.face(data, "500", 20, 100));
        m.setTextSize(100);
        float em = m.measureText(DateFormat.format(date, System.currentTimeMillis()).toString()) / 100;
        float fixed = 8 + 23;
        if (wx != null) {
            em += m.measureText(wx.optString("text")) / 100;
            fixed += 1.2f + 23 + 24 + 5.5f;
        }
        if (slot != null) {
            em += m.measureText(slot.optString("slot")) / 100;
            fixed += 1.2f + 23 + 19 + 6;
        }
        float size = (getWidth() / f - fixed) / em - 0.05f;
        if (slot != null && size < 12.5f) { // too narrow for three: it becomes a bubble too
            size = (getWidth() / f - fixed + 1.2f + 23 + 19 + 6) / (em - m.measureText(slot.optString("slot")) / 100) - 0.05f;
            slot = null;
        }
        size = Math.max(8, Math.min(17.2f, size));
        barH = px(2.85f * size);

        bar = new FrameLayout(getContext());
        Glass.put(bar, glass(barH / 2f), barH / 2f);
        FrameLayout inner = new FrameLayout(getContext()); // cuts what is inside, but not the shadow around the bar
        float corner = barH / 2f;
        inner.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), corner); }
        });
        inner.setClipToOutline(true);
        bar.addView(inner, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout row = row();
        row.setGravity(Gravity.CENTER);
        inner.addView(row, new FrameLayout.LayoutParams(-1, barH));
        body = new FrameLayout(getContext());
        inner.addView(body, new FrameLayout.LayoutParams(-1, 0, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        TextClock day = new TextClock(getContext());
        day.setFormat12Hour(date);
        day.setFormat24Hour(date);
        if (now.has("zone")) day.setTimeZone(now.optString("zone"));
        style(day, size, 20);
        segment(row, 0, day, null, now.optInt("dateHit", -1));
        if (wx != null) {
            LinearLayout s = row();
            s.addView(picture(wx.optString("icon"), false), new LinearLayout.LayoutParams(px(24), px(24)));
            s.addView(space(5.5f));
            s.addView(text(wx.optString("text"), size, 20));
            segment(row, 1, s, wx.optString("words") + ", " + wx.optString("text"), wx.optInt("hit", -1));
        }
        if (slot != null) {
            LinearLayout s = row();
            s.addView(picture(slot.optString("icon"), true), new LinearLayout.LayoutParams(px(19), px(19)));
            s.addView(space(6));
            s.addView(text(slot.optString("slot"), size, 20));
            segment(row, 2, s, slot.optString("title") + ", " + slot.optString("slot"), slot.optInt("hit", -1));
        }
        addView(bar);
        row.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.makeMeasureSpec(barH, MeasureSpec.EXACTLY));
        narrow = Math.min(getWidth(), row.getMeasuredWidth() + px(10));
        wide = narrow;

        int from = slot == null ? 0 : 1, n = Math.min(getWidth() < 300 * f ? 3 : 5, items.length() - from);
        for (int i = 0; i < n; i++) chips.add(new Chip(items.optJSONObject(from + i), n));
        for (Chip k : chips) addView(k.view);
        if (n == 1) {
            Chip k = chips.get(0);
            k.on = true;
            k.width = 1;
            // The same bubble as before the redraw doesn't start running again.
            if (!k.item.optString("title").equals(ticked)) post(() -> k.title.run(2));
        }
        place();
        invalidate();
    }

    private void segment(LinearLayout row, int which, View content, String words, int hit) {
        if (which > 0) {
            View rule = new View(getContext());
            rule.setBackgroundColor(ink & 0xffffff | 0x73000000);
            row.addView(rule, new LinearLayout.LayoutParams(px(1.2f), px(18)));
        }
        FrameLayout s = new FrameLayout(getContext());
        s.addView(content, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        s.setPadding(px(11.5f), 0, px(11.5f), 0);
        if (words != null) s.setContentDescription(words);
        press(s, true, () -> toggle(which, hit), () -> go(hit));
        s.setTag(which);
        segments.add(s);
        row.addView(s, new LinearLayout.LayoutParams(-2, -1));
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(getContext());
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setBaselineAligned(false);
        return l;
    }

    private View space(float dp) {
        View v = new View(getContext());
        v.setLayoutParams(new LinearLayout.LayoutParams(px(dp), 1));
        return v;
    }

    private ImageView picture(String name, boolean tint) {
        ImageView v = new ImageView(getContext());
        v.setImageDrawable(drawable(name));
        if (tint) v.setImageTintList(ColorStateList.valueOf(ink));
        v.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }

    private Drawable drawable(String name) {
        int id = id(getResources(), name, "drawable");
        return id == 0 ? null : getContext().getDrawable(id);
    }

    private TextView text(String s, float size, int opsz) {
        TextView v = new TextView(getContext());
        v.setText(s);
        style(v, size, opsz);
        return v;
    }

    private void style(TextView v, float size, int opsz) {
        v.setTextSize(0, size * f);
        v.setTextColor(ink);
        v.setIncludeFontPadding(false);
        v.setSingleLine(true);
        v.setTypeface(Fonts.face(data, "500", opsz, 100));
        if (ink == 0xffffffff) v.setShadowLayer(5, 0, 1, 0x66000000);
    }

    private TextPaint paint(float size, int opsz) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(Fonts.face(data, "500", opsz, 100));
        p.setTextSize(size * f);
        p.setColor(ink);
        if (ink == 0xffffffff) p.setShadowLayer(5, 0, 1, 0x66000000);
        return p;
    }

    /** The shadow around it, the milky fill, a brighter rim. */
    private Drawable glass(float corner) {
        boolean dark = ink != 0xffffffff;
        GradientDrawable fill = new GradientDrawable(), rim = new GradientDrawable();
        fill.setColor(dark ? 0x66ffffff : 0x36ffffff);
        fill.setCornerRadius(corner);
        rim.setStroke(Math.max(1, Math.round(1.2f * density)), dark ? 0x59ffffff : 0x30ffffff);
        rim.setCornerRadius(corner);
        LayerDrawable l = new LayerDrawable(new Drawable[] {drawable("pill_shadow"), fill, rim});
        l.setPaddingMode(LayerDrawable.PADDING_MODE_STACK);
        int out = Math.round(-12 * density), in = Math.round(0.6f * density);
        l.setLayerInset(0, out, out, out, out);
        l.setLayerInset(2, in, in, in, in);
        return l;
    }

    /** A bubble: its picture, and when it is stretched also its title and time. */
    private final class Chip {
        final JSONObject item;
        final FrameLayout view = new FrameLayout(getContext());
        final Ticker title;
        final LinearLayout label = row();
        final int full; // width of the label
        boolean on;
        float width; // 0 = round, 1 = stretched
        ValueAnimator anim;

        Chip(JSONObject item, int count) {
            this.item = item;
            Glass.put(view, glass(chipH / 2f), chipH / 2f);
            FrameLayout inner = new FrameLayout(getContext());
            view.addView(inner, new FrameLayout.LayoutParams(-1, -1));
            LinearLayout row = row();
            row.addView(space(11));
            row.addView(picture(item.optString("icon"), true), new LinearLayout.LayoutParams(px(20), px(20)));
            row.addView(space(8));
            title = new Ticker(getContext(), item.optString("title"), paint(16, 16));
            int room = getWidth() - chipH * count - px(6) * (count - 1) - px(8), rest = 0;
            String when = item.optString("brief");
            TextView time = when.isEmpty() ? null : text(when, 16, 16);
            if (time != null) rest = px(8) + (int) Math.ceil(time.getPaint().measureText(when)) + 2;
            boolean x = item.optBoolean("dismiss");
            if (x) rest += px(30);
            int w = Math.max(px(24), Math.min(title.natural(), room - rest));
            full = w + rest;
            label.addView(title, new LinearLayout.LayoutParams(w, -1));
            if (time != null) {
                time.setAlpha(0.85f);
                label.addView(space(8));
                label.addView(time);
            }
            if (x) {
                ImageView v = picture(item.optString("act"), true);
                v.setPadding(px(9), px(12), px(3), px(12));
                v.setContentDescription(item.optString("actWords"));
                press(v, true, () -> { if (on) go(item.optInt("actHit", -1)); }, () -> {});
                label.addView(v, new LinearLayout.LayoutParams(px(30), -1));
            }
            row.addView(label, new LinearLayout.LayoutParams(full + px(20), -1));
            // Wider than the bubble while that is round; the bubble cuts it off.
            FrameLayout.LayoutParams all = new FrameLayout.LayoutParams(px(39) + full + px(20), -1);
            inner.addView(row, all);
            view.setContentDescription(item.optString("title") + ", " + when);
            press(view, true, () -> { if (on) go(item.optInt("hit", -1)); else stretch(this); }, () -> go(item.optInt("hit", -1)));
        }

        int width() { return chipH + Math.round(width * (full + px(8))); }

        void to(boolean wide) {
            if (on == wide) return;
            on = wide;
            title.stop();
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(width, wide ? 1 : 0).setDuration(400);
            anim.setInterpolator(new PathInterpolator(0.25f, 0.1f, 0.25f, 1));
            anim.addUpdateListener(a -> {
                width = (float) a.getAnimatedValue();
                place();
            });
            anim.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator a) {
                    if (anim != a) return;
                    anim = null;
                    if (on) title.run(ValueAnimator.INFINITE);
                    settle();
                }
            });
            anim.start();
        }
    }

    /** Stretches one bubble and lets the others go round; null = all round. */
    private void stretch(Chip chip) {
        if (chips.size() < 2) return;
        for (Chip k : chips) k.to(k == chip);
        removeCallbacks(shutChip);
        if (chip != null) postDelayed(shutChip, CLOSE);
    }

    // ---- The opened bar ----

    private void toggle(int which, int hit) {
        if (open == which) {
            close(true);
            return;
        }
        int room = getHeight() - barH;
        if (room < px(44)) { // no room to open into
            go(hit);
            return;
        }
        body.removeAllViews();
        needs = getWidth();
        int want = which == 0 ? agenda(hit) : which == 1 ? forecast(hit) : detail();
        open = which;
        for (View s : segments) mark(s, (int) s.getTag() == which);
        target = Math.min(want, room);
        ViewGroup.LayoutParams p = body.getLayoutParams();
        ((FrameLayout.LayoutParams) p).topMargin = barH;
        p.height = target;
        p.width = needs; // from the start: it is uncovered, not squeezed
        body.setLayoutParams(p);
        body.setAlpha(0);
        body.animate().alpha(1).setStartDelay(100).setDuration(250);
        grow(target);
        rearm();
    }

    private void close(boolean slowly) {
        removeCallbacks(shut);
        if (open < 0) return;
        open = -1;
        for (View s : segments) mark(s, false);
        body.animate().alpha(0).setStartDelay(0).setDuration(150);
        if (slowly) {
            grow(0);
        } else {
            if (growing != null) growing.cancel();
            growing = null;
            grown = 0;
            wide = narrow;
            body.removeAllViews();
            place();
            settle();
        }
    }

    private void grow(float to) {
        if (growing != null) growing.cancel();
        float from = grown, fromWide = wide, toWide = to > 0 ? needs : narrow;
        ValueAnimator a = ValueAnimator.ofFloat(0, 1).setDuration(380);
        a.setInterpolator(to > 0 ? new PathInterpolator(0.3f, 1.2f, 0.4f, 1) : new PathInterpolator(0.3f, 0, 0.2f, 1));
        a.addUpdateListener(x -> {
            float t = (float) x.getAnimatedValue();
            grown = from + (to - from) * t;
            wide = Math.min(getWidth(), fromWide + (toWide - fromWide) * t);
            place();
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator x) {
                if (growing != x) return;
                growing = null;
                if (open < 0) body.removeAllViews();
                else for (Ticker t : tickers) t.run(ValueAnimator.INFINITE);
                settle();
            }
        });
        growing = a;
        a.start();
    }

    private void rearm() {
        removeCallbacks(shut);
        if (open >= 0) postDelayed(shut, CLOSE);
    }

    private void mark(View s, boolean on) {
        if (!on) {
            s.setBackground(null);
            return;
        }
        GradientDrawable d = new GradientDrawable();
        d.setColor(0x33ffffff);
        d.setCornerRadius(px(17));
        InsetDrawable i = new InsetDrawable(d, px(2), px(7), px(2), px(7)) {
            @Override public boolean getPadding(android.graphics.Rect r) { r.setEmpty(); return false; }
        };
        s.setBackground(i);
    }

    private final List<Ticker> tickers = new ArrayList<>();

    private View line() {
        View v = new View(getContext());
        v.setBackgroundColor(ink & 0xffffff | 0x38000000);
        return v;
    }

    /** Today's and tomorrow's events; past four of them the list slides. */
    private int agenda(int hit) {
        tickers.clear();
        JSONArray a = now.optJSONArray("agenda");
        if (a == null || a.length() == 0) {
            two("ic_event", "Nothing today or tomorrow", "", hit, null);
            return px(48);
        }
        LinearLayout list = new LinearLayout(getContext());
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, px(5), 0, px(5));
        String before = "";
        for (int i = 0; i < a.length(); i++) {
            JSONArray e = a.optJSONArray(i);
            LinearLayout r = row();
            r.setPadding(px(16), 0, px(16), 0);
            TextView day = text(e.optString(0).equals(before) ? "" : e.optString(0), 15, 15);
            before = e.optString(0);
            day.setAlpha(0.75f);
            r.addView(day, new LinearLayout.LayoutParams(px(78), -2));
            TextView name = text(e.optString(1), 15, 15);
            name.setEllipsize(TextUtils.TruncateAt.END);
            r.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            r.addView(space(10));
            TextView time = text(e.optString(2), 15, 15);
            time.setAlpha(0.85f);
            r.addView(time);
            r.setContentDescription(before + ", " + e.optString(1) + ", " + e.optString(2));
            int each = e.optInt(3, -1);
            press(r, false, () -> go(each), () -> go(each));
            list.addView(r, new LinearLayout.LayoutParams(-1, px(28)));
        }
        ScrollView s = new ScrollView(getContext()) {
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN && (canScrollVertically(1) || canScrollVertically(-1))) keep(this);
                return super.dispatchTouchEvent(e);
            }
        };
        s.setVerticalScrollBarEnabled(false);
        s.setOverScrollMode(OVER_SCROLL_NEVER);
        s.setVerticalFadingEdgeEnabled(true);
        s.setFadingEdgeLength(px(22));
        s.setOnScrollChangeListener((v, x, y, ox, oy) -> rearm());
        s.addView(list);
        body.addView(s, new FrameLayout.LayoutParams(-1, -1));
        body.addView(line(), new FrameLayout.LayoutParams(-1, Math.max(1, Math.round(density))));
        return Math.max(px(48), Math.round(Math.min(a.length(), 4.4f) * px(28)) + px(10));
    }

    private int forecast(int hit) {
        tickers.clear();
        JSONArray steps = now.optJSONObject("wx").optJSONArray("steps");
        HorizontalScrollView s = new HorizontalScrollView(getContext()) {
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) keep(this);
                return super.dispatchTouchEvent(e);
            }
        };
        s.setHorizontalScrollBarEnabled(false);
        s.setOverScrollMode(OVER_SCROLL_NEVER);
        s.setHorizontalFadingEdgeEnabled(true);
        s.setFadingEdgeLength(px(40));
        s.setOnScrollChangeListener((v, x, y, ox, oy) -> rearm());
        View f = new Forecast(steps);
        f.setContentDescription(now.optJSONObject("wx").optString("words"));
        press(f, false, () -> go(hit), () -> go(hit));
        s.addView(f, new FrameLayout.LayoutParams(-2, -1));
        body.addView(s, new FrameLayout.LayoutParams(-1, -1));
        body.addView(line(), new FrameLayout.LayoutParams(-1, Math.max(1, Math.round(density))));
        return px(62);
    }

    /** A column for each hour, then for each day: when, the sky, how warm. */
    private final class Forecast extends View {
        final JSONArray steps;
        final TextPaint p = paint(13, 14);
        final Drawable[] pictures;

        Forecast(JSONArray steps) {
            super(Panel.this.getContext());
            this.steps = steps;
            pictures = new Drawable[steps.length()];
            for (int i = 0; i < pictures.length; i++) pictures[i] = drawable(steps.optJSONArray(i).optString(1));
            p.setTextAlign(Paint.Align.CENTER);
        }

        int width(int i) { return px(steps.optJSONArray(i).optInt(3) == 1 ? 62 : 48); }

        @Override
        protected void onMeasure(int w, int h) {
            int all = px(12);
            for (int i = 0; i < pictures.length; i++) all += width(i);
            setMeasuredDimension(all, MeasureSpec.getSize(h));
        }

        @Override
        protected void onDraw(Canvas c) {
            int x = px(6), pic = px(21), mid = getHeight() / 2;
            p.setColor(ink);
            for (int i = 0; i < pictures.length; i++) {
                JSONArray s = steps.optJSONArray(i);
                int w = width(i), cx = x + w / 2;
                c.drawText(s.optString(0), cx, mid - px(14.5f), p);
                c.drawText(s.optString(2), cx, mid + px(24), p);
                if (pictures[i] != null) {
                    pictures[i].setBounds(cx - pic / 2, mid - pic / 2, cx + pic / 2, mid + pic / 2);
                    pictures[i].draw(c);
                }
                if (s.optInt(4) == 1) {
                    p.setAlpha(0x59);
                    c.drawRect(x, px(10), x + Math.max(1, density), getHeight() - px(10), p);
                    p.setAlpha(255);
                }
                x += w;
            }
        }
    }

    /** More about what is in the third place. */
    private int detail() {
        tickers.clear();
        JSONObject i = now.optJSONArray("items").optJSONObject(0);
        String sub = i.optString("sub");
        long at = i.optLong("at"), left = (at - System.currentTimeMillis()) / 60_000;
        if (at > 0 && left > 0) sub += ", in " + (left >= 60 ? left / 60 + " h " : "") + left % 60 + " min";
        two(i.optString("icon"), i.optString("title"), sub, i.optInt("hit", -1), i);
        return px(62);
    }

    private void two(String icon, String title, String sub, int hit, JSONObject item) {
        LinearLayout r = row();
        r.setPadding(px(16), 0, px(16), 0);
        r.addView(picture(icon, true), new LinearLayout.LayoutParams(px(20), px(20)));
        r.addView(space(10));
        LinearLayout t = new LinearLayout(getContext());
        t.setOrientation(LinearLayout.VERTICAL);
        int longest = 0;
        for (int i = 0; i < 2; i++) {
            if (i == 1 && sub.isEmpty()) break;
            Ticker k = new Ticker(getContext(), i == 0 ? title : sub, paint(i == 0 ? 16 : 15, 16));
            if (i == 1) k.setAlpha(0.85f);
            tickers.add(k);
            longest = Math.max(longest, k.natural());
            t.addView(k, new LinearLayout.LayoutParams(-1, px(i == 0 ? 21 : 20)));
        }
        needs = Math.max(narrow, Math.min(getWidth(), longest + px(16 + 20 + 10 + 18) + (item != null && item.has("act") ? px(36) : 0)));
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        r.setContentDescription(title + ", " + sub);
        press(r, false, () -> go(hit), () -> go(hit));
        if (item != null && item.has("act")) {
            ImageView a = picture(item.optString("act"), true);
            a.setPadding(px(11), px(11), px(9), px(11));
            a.setContentDescription(item.optString("actWords"));
            press(a, true, () -> go(item.optInt("actHit", -1)), () -> {});
            r.addView(a, new LinearLayout.LayoutParams(px(42), px(44)));
            r.setPadding(px(16), 0, px(8), 0);
        }
        body.addView(r, new FrameLayout.LayoutParams(-1, -1));
        body.addView(line(), new FrameLayout.LayoutParams(-1, Math.max(1, Math.round(density))));
    }

    // ---- Places ----

    /** Sizes and places everything for this moment. Runs for each step of a motion, without troubling the launcher's layout. */
    private void place() {
        int w = getWidth();
        if (bar == null || w == 0) return;
        int h = barH + Math.max(0, Math.round(grown));
        int b = Math.round(wide);
        put(bar, (w - b) / 2, 0, b, h);
        if (chips.isEmpty()) return;
        int all = px(6) * (chips.size() - 1);
        for (Chip k : chips) all += k.width();
        // Where the opened bar leaves no room for the bubbles they step aside.
        float alpha = barH + gap + chipH > getHeight() ? 0
                : barH + target + gap + chipH <= getHeight() || target == 0 ? 1 : Math.max(0, 1 - grown / target * 2);
        int x = (w - all) / 2;
        for (Chip k : chips) {
            put(k.view, x, h + gap, k.width(), chipH);
            k.view.setAlpha(alpha);
            k.view.setVisibility(alpha == 0 ? INVISIBLE : VISIBLE);
            k.label.setAlpha(Math.max(0, k.width * 1.5f - 0.5f));
            x += k.width() + px(6);
        }
    }

    private static void put(View v, int x, int y, int w, int h) {
        v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        v.layout(x, y, x + w, y + h);
    }

    @Override
    protected void onMeasure(int w, int h) { setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h)); }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) { place(); }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        if (now != null && w > 0 && (w != ow || bar == null)) build();
        else close(false);
    }

    @Override
    public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (visible) {
            if (chips.size() == 1) post(() -> { if (chips.size() == 1) chips.get(0).title.run(2); });
        } else {
            close(false);
            if (chips.size() == 1) chips.get(0).title.stop();
            else for (Chip k : chips) if (k.on) stretch(null);
            settle();
        }
    }

    // ---- Touch ----

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            touching = true;
            rearm();
        }
        boolean r = super.dispatchTouchEvent(e);
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL || !r) {
            touching = false;
            if (waiting != null) post(this::settle);
        }
        return r;
    }

    /** The launcher shall not take this swipe for its pages, the app drawer or the notifications. */
    private static void keep(View v) { v.getParent().requestDisallowInterceptTouchEvent(true); }

    /** Tap and hold. A hold here opens the app; elsewhere on the widget it still picks up the widget. */
    private void press(View v, boolean shrink, Runnable tap, Runnable hold) {
        v.setOnClickListener(x -> tap.run());
        v.setOnTouchListener(new OnTouchListener() {
            private float x, y;
            private boolean down;
            private final Runnable held = () -> {
                end();
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                hold.run();
            };

            private void end() {
                down = false;
                v.removeCallbacks(held);
                if (shrink) v.animate().scaleX(1).scaleY(1).setDuration(150);
            }

            @Override public boolean onTouch(View w, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        down = true;
                        x = e.getRawX();
                        y = e.getRawY();
                        for (ViewParent p = v.getParent(); p instanceof View; p = p.getParent()) ((View) p).cancelLongPress();
                        v.postDelayed(held, HOLD);
                        if (shrink) v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(120);
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (down && Math.hypot(e.getRawX() - x, e.getRawY() - y) > slop) end();
                        break;
                    case MotionEvent.ACTION_UP:
                        if (down) {
                            end();
                            v.performClick();
                        }
                        break;
                    case MotionEvent.ACTION_CANCEL:
                        end();
                        break;
                    default:
                }
                return true;
            }
        });
    }

    /** Clicks the widget's hidden view that opens it. */
    private void go(int hit) {
        View v = hit < 0 ? null : ((View) getParent()).findViewById(id(getResources(), "h" + hit, "id"));
        if (v == null) return;
        v.performClick();
        postDelayed(() -> { close(true); stretch(null); }, 400);
    }
}
