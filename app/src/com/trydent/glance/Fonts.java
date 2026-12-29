package com.trydent.glance;

import android.content.res.AssetManager;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextWatcher;
import android.text.style.CharacterStyle;
import android.widget.TextClock;
import android.widget.TextView;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Google Sans Flex for the widget's texts, by their tags. Runs in the launcher (by the hook) and in the preview. */
final class Fonts {
    private static final Map<String, Typeface> FACES = new ConcurrentHashMap<>();

    private static final java.io.File MOTO = new java.io.File("/product/fonts/Newfont_Regular.ttf");

    private Fonts() {}

    /** The view was inflated with this app's resources, so its assets hold the font. */
    static void dress(TextView v) {
        String[] tag = ((String) v.getTag()).split(":");
        if (tag[0].equals("glancemoto")) {
            moto(v, Integer.parseInt(tag[1]));
        } else if (tag.length > 3 && tag[3].equals("data")) {
            Panel.watch(v);
        } else if (tag[1].equals("clock")) {
            v.setLetterSpacing(tag.length > 3 ? Float.parseFloat(tag[3]) : 0);
            v.setTypeface(face(v, tag[2], 144, 100));
            v.addOnLayoutChangeListener((x, l, t, r, b, ol, ot, or, ob) -> v.post(() -> {
                raiseColon(v);
                fit(v, tag[2]);
            }));
            v.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int n, int m) {}
                @Override public void onTextChanged(CharSequence s, int a, int n, int m) {}
                @Override public void afterTextChanged(Editable s) { fit(v, tag[2]); }
            });
        } else {
            v.setTypeface(face(v, tag[1], Integer.parseInt(tag[2]), 100));
        }
    }

    /**
     * Motorola's clock digits, a font of the phone itself; loaded by file, as Motorola's Android turns its name, moto_time,
     * into the normal system font. They come in one thin weight: an outline makes them thicker, 450 being
     * that of the razr logo. They have no width axis either, so a time that is too wide is squeezed.
     */
    private static void moto(TextView v, int weight) {
        if (!MOTO.canRead()) return;
        v.setTypeface(FACES.computeIfAbsent("moto", k -> new Typeface.Builder(MOTO).build()));
        v.setLetterSpacing(0);
        TextPaint p = v.getPaint();
        p.setStyle(Paint.Style.FILL_AND_STROKE);
        p.setStrokeJoin(Paint.Join.ROUND);
        v.addOnLayoutChangeListener((x, l, t, r, b, ol, ot, or, ob) -> v.post(() -> fitMoto(v, weight)));
        v.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int n, int m) {}
            @Override public void onTextChanged(CharSequence s, int a, int n, int m) {}
            @Override public void afterTextChanged(Editable s) { fitMoto(v, weight); }
        });
    }

    private static void fitMoto(TextView v, int weight) {
        if (v.getWidth() == 0 || v.getText().length() == 0) return;
        Paint p = new Paint();
        p.setTypeface(v.getTypeface());
        p.setTextSize(v.getTextSize());
        float line = Math.max(0, weight - 100) * 0.00012f * v.getTextSize();
        float all = p.measureText(v.getText().length() >= 5 ? "00:00" : "0:00") + line;
        float squeeze = Math.min(1, v.getWidth() / all);
        v.setTranslationY(0.928f * v.getTextSize() + p.ascent());
        if (v.getPaint().getStrokeWidth() != line) {
            v.getPaint().setStrokeWidth(line);
            v.setTextScaleX(squeeze * 0.999f); // a redraw alone keeps the old outline; a change of width lays the text out again
        }
        if (v.getTextScaleX() != squeeze) v.setTextScaleX(squeeze);
    }

    /** Lifts the colon to the middle of the digits; the font sets it on the baseline. */
    private static void raiseColon(TextView v) {
        if (!(v instanceof TextClock)) return;
        TextClock c = (TextClock) v;
        if (!(c.getFormat12Hour() instanceof Spanned)) c.setFormat12Hour(raised(c.getFormat12Hour()));
        if (!(c.getFormat24Hour() instanceof Spanned)) c.setFormat24Hour(raised(c.getFormat24Hour()));
    }

    private static CharSequence raised(CharSequence format) {
        int at = format == null ? -1 : format.toString().indexOf(':');
        if (at < 0) return format;
        SpannableString s = new SpannableString(format);
        s.setSpan(new CharacterStyle() {
            @Override public void updateDrawState(TextPaint p) { p.baselineShift -= Math.round(0.087f * p.getTextSize()); }
        }, at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    /** Picks the digits' width so the time fills the view, whatever its text size. */
    private static void fit(TextView v, String weight) {
        if (v.getWidth() == 0 || v.getText().length() == 0) return;
        // Measured with the widest digits, not the real time: the digits keep their shape from minute to minute.
        String all = v.getText().length() >= 5 ? "00:00" : "0:00";
        Paint p = new Paint();
        p.setLetterSpacing(v.getLetterSpacing());
        p.setTextSize(v.getTextSize());
        int lo = 60, hi = 151;
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            p.setTypeface(face(v, weight, 144, mid));
            if (p.measureText(all) <= v.getWidth()) lo = mid; else hi = mid - 1;
        }
        Typeface t = face(v, weight, 144, lo);
        p.setTypeface(t);
        v.setTranslationY(0.928f * v.getTextSize() + p.ascent()); // the baseline of the built-in font, for which the room is made
        if (v.getTypeface() != t) v.setTypeface(t);
    }

    static Typeface face(TextView v, String weight, int opsz, int wdth) {
        AssetManager assets = v.getResources().getAssets();
        return FACES.computeIfAbsent(weight + ":" + opsz + ":" + wdth, k -> new Typeface.Builder(assets, "clock.ttf")
                .setFontVariationSettings("'wght' " + weight + ", 'opsz' " + opsz + ", 'wdth' " + wdth).build());
    }
}
