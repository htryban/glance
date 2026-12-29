package com.trydent.glance;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.WallpaperColors;
import android.app.WallpaperManager;
import android.appwidget.AppWidgetManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.util.Log;
import android.util.SizeF;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Gathers what there is to show, draws it for every placed widget, and books the next redraw. */
final class Updater {
    private static final long HOUR = 3_600_000L;
    /**
     * Shape of the clock's digits in Roboto Flex, in units of the text size: height of a digit, baseline below the top of
     * the view, view height, and the empty strip before the first digit.
     */
    private static final float DIGIT = 0.711f, BASE = 0.928f, BOX = 1.172f, SIDE = 0.065f;
    /** Between the digits and the pill, in the same units. */
    private static final float GAP = 0.247f;
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    /** Everything on the widget at one moment. */
    static final class State {
        Weather weather = new Weather();
        /** What there is today, the most important first. */
        List<Card> cards = new ArrayList<>();
        /** Today's and tomorrow's events. */
        List<Card> agenda = new ArrayList<>();
        boolean dark;
        float scale = 1;
        boolean fahrenheit;
        long now;
        /** Tests only: another time zone for the clock. */
        String zone;
    }

    private Updater() {}

    static void refresh(Context c) { refresh(c, null); }

    static void refresh(Context c, BroadcastReceiver.PendingResult done) {
        Context app = c.getApplicationContext();
        WORK.execute(() -> {
            try {
                draw(app);
            } catch (RuntimeException e) {
                Log.e("Glance", "redraw failed", e);
            } finally {
                if (done != null) done.finish();
            }
        });
    }

    static synchronized void draw(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, GlanceWidget.class));
        if (ids.length == 0) return;
        Clock next = new Clock(System.currentTimeMillis());
        State s = gather(c, next);
        show(c, m, ids, s);
        AlarmManager am = c.getSystemService(AlarmManager.class);
        // Not a wake-up alarm: with the phone asleep the redraw waits and runs as soon as it wakes.
        if (am.canScheduleExactAlarms()) am.setExact(AlarmManager.RTC, next.next, tick(c));
        else am.set(AlarmManager.RTC, next.next, tick(c));
        if (next.now - Weather.fetchedAt(new Prefs(c)) > 60 * 60_000L || s.weather.known() && s.weather.steps.size() < 24) Jobs.weatherNow(c);
    }

    static void show(Context c, AppWidgetManager m, int[] ids, State s) {
        for (int id : ids) {
            Bundle o = m.getAppWidgetOptions(id);
            List<SizeF> sizes = o.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF.class);
            if (sizes == null || sizes.isEmpty()) {
                sizes = List.of(new SizeF(Math.max(170, o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 340)),
                        Math.max(60, o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 190))));
            }
            Log.i("Glance", "widget " + id + " " + sizes);
            Map<SizeF, RemoteViews> views = new HashMap<>();
            // Moto's launcher reports a third less height than the widget gets, so taller designs go along; the widget
            // takes the largest one that really fits.
            int each = Math.max(1, 8 / sizes.size());
            for (SizeF z : sizes) {
                for (int i = 0; i < each && views.size() < 8; i++) {
                    float h = z.getHeight() * (each == 1 ? 1 : 1 + 0.6f * i / (each - 1));
                    views.put(new SizeF(z.getWidth(), h), views(c, s, z.getWidth(), h));
                }
            }
            m.updateAppWidget(id, new RemoteViews(views));
        }
    }

    static void cancel(Context c) { c.getSystemService(AlarmManager.class).cancel(tick(c)); }

    private static PendingIntent tick(Context c) {
        return PendingIntent.getBroadcast(c, 0, new Intent(c, Events.class).setAction(Events.TICK),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static State gather(Context c, Clock next) {
        Prefs p = new Prefs(c);
        State s = new State();
        s.now = next.now;
        s.scale = p.scale();
        s.fahrenheit = p.fahrenheit();
        s.dark = dark(c, p);
        s.weather = Weather.read(p, next.now);
        s.cards.addAll(Agenda.cards(c, p, next.now, next, s.agenda));
        s.cards.addAll(Notices.cards(c, p, next.now, next));
        if (p.rain() && s.weather.wetAt > 0) {
            String at = hour(s.weather.wetAt);
            Card r = new Card(R.drawable.ic_umbrella, Weather.snow(s.weather.wetCode) ? "Snow" : "Rain",
                    s.weather.wetChance + "% chance around " + at, s.weather.wetAt);
            r.rank = 2;
            r.slot = at;
            r.brief = "around " + at;
            r.open = Taps.weather(c, p);
            s.cards.add(r);
        }
        AlarmManager.AlarmClockInfo a = c.getSystemService(AlarmManager.class).getNextAlarmClock();
        Card alarm = null;
        if (p.alarm() && a != null && a.getTriggerTime() > next.now) {
            ZoneId zone = ZoneId.systemDefault();
            LocalDate day = java.time.Instant.ofEpochMilli(a.getTriggerTime()).atZone(zone).toLocalDate();
            long in = a.getTriggerTime() - next.now, evening = day.minusDays(1).atTime(22, 0).atZone(zone).toInstant().toEpochMilli();
            next.at(a.getTriggerTime() + 1000);
            next.at(a.getTriggerTime() - 24 * HOUR);
            next.at(evening);
            // Alone it always has the third place in the bar; next to other things it waits for the evening before.
            if (in <= 24 * HOUR && (s.cards.isEmpty() || next.now >= evening)) {
                String at = DateFormat.getTimeFormat(c).format(new Date(a.getTriggerTime()));
                alarm = new Card(R.drawable.ic_alarm, "Alarm", day.equals(LocalDate.now()) ? "Today" : "Tomorrow", a.getTriggerTime());
                alarm.rank = 4;
                alarm.slot = alarm.brief = at;
                alarm.at = a.getTriggerTime();
                alarm.open = Taps.clock(c);
                s.cards.add(alarm);
            }
        }
        s.cards.sort(Comparator.<Card>comparingInt(k -> k.rank).thenComparingLong(k -> k.order));
        next.at(LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli());
        next.at((next.now / HOUR + 1) * HOUR); // the hourly forecast moves on, and 9:59 becomes 10:00
        return s;
    }

    /** "4 PM", or "16" where clocks run to 24. */
    private static String hour(long t) {
        return DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), "j"), t).toString();
    }

    private static boolean dark(Context c, Prefs p) {
        if (!p.color().equals("auto")) return p.color().equals("dark");
        WallpaperColors w = WallpaperManager.getInstance(c).getWallpaperColors(WallpaperManager.FLAG_SYSTEM);
        return w != null && (w.getColorHints() & WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0;
    }

    /** The widget for a room of w x h dp. */
    static RemoteViews views(Context c, State s, float w, float h) {
        float font = Math.min(1.3f, c.getResources().getConfiguration().fontScale) * s.scale;
        boolean flat = h < 125;
        // One row high: clock and date at the start, the next thing beside them.
        boolean beside = flat && w >= 300;
        // Beside: plain text of dateSp. Otherwise a glass pill with texts of pillT dp, as large as the width allows.
        float dateSp = Math.min(17 * s.scale, w * 0.5f / 10.8f * s.scale / font), chipH = 9 + 42 * font;
        Card first = s.cards.isEmpty() ? null : s.cards.get(0);
        boolean slot = first != null && !beside;
        float pillT = pillText(c, s, w - 16, slot);
        pillT = Math.min(17.2f * font, pillT);
        float lineH = beside ? dateSp * font / s.scale * 1.25f + 4 : 2.85f * pillT;
        RemoteViews v = new RemoteViews(c.getPackageName(), beside ? s.dark ? R.layout.w_wide_dark : R.layout.w_wide
                : s.dark ? R.layout.w_main_dark : R.layout.w_main, build(c));

        // The clock's box takes about 70% of the widget's width, centered. Its text size follows from the height that is
        // left, the digits' width makes up the rest.
        boolean two = fourDigits(c, s);
        float natural = beside ? two ? 2.75f : 2.25f : two ? 2.45f : 2.03f, full = two ? 3.2f : 2.6f; // width of the time in text sizes
        float top = beside ? 2 : 5, gap = beside ? 0 : flat ? 0.1f : GAP;
        float room = h - lineH - (beside ? 7 : top + 3), across = w * (beside ? 0.48f : two ? 0.80f : 0.70f);
        float largest = across / natural, smallest = across / full, tall = DIGIT + gap;
        float size = room / tall;
        if (!flat) {
            size = (room - chipH) / tall;
            if (size < smallest) size = room / tall; // too low for the bubbles
        }
        size = Math.max(30, Math.min(size, largest));
        float em = Math.min(across / size, two ? 4 : 3.12f);
        float over = em - (two ? 1.984f : 1.547f); // against the font's normal width; it narrows more slowly than it widens
        float wdth = 100 + over / (over < 0 ? two ? 0.0154f : 0.012f : two ? 0.0217f : 0.0163f);
        int step = Math.max(0, Math.min(21, (int) ((wdth - 88) / 3)));
        // Past the font's widest digits the rest is letter spacing. (Google Sans Flex goes further, see Fonts.)
        if (step == 21) step += Math.max(0, Math.min(6, (int) ((em - (two ? 3.091f : 2.378f)) / (two ? 0.12f : 0.09f)))); // the space after the last digit does not count
        RemoteViews clock = new RemoteViews(c.getPackageName(), c.getResources().getIdentifier(
                "w_clock_" + (new Prefs(c).clockFont().equals("moto") ? "moto" : String.valueOf(step)) + (s.dark ? "_dark" : ""), "layout", c.getPackageName()));
        clock.setTextViewTextSize(R.id.clock, TypedValue.COMPLEX_UNIT_DIP, size);
        clock.setOnClickPendingIntent(R.id.clock, Taps.clock(c));
        if (s.zone != null) clock.setString(R.id.clock, "setTimeZone", s.zone);
        v.removeAllViews(R.id.clock_box);
        v.addView(R.id.clock_box, clock);
        v.setViewLayoutHeight(R.id.clock_box, BOX * size, TypedValue.COMPLEX_UNIT_DIP);
        v.setViewLayoutWidth(R.id.clock_box, em * size, TypedValue.COMPLEX_UNIT_DIP);
        if (beside) v.setViewLayoutMargin(R.id.clock_box, RemoteViews.MARGIN_START, -SIDE * size, TypedValue.COMPLEX_UNIT_DIP);
        v.setViewLayoutMargin(R.id.clock_box, RemoteViews.MARGIN_TOP, top - (BASE - DIGIT) * size, TypedValue.COMPLEX_UNIT_DIP);
        v.setViewLayoutMargin(R.id.clock_box, RemoteViews.MARGIN_BOTTOM, (beside ? 5 : gap * size) - (BOX - BASE) * size, TypedValue.COMPLEX_UNIT_DIP);

        String date = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEMMMd");
        v.setCharSequence(R.id.date, "setFormat12Hour", date);
        v.setCharSequence(R.id.date, "setFormat24Hour", date);
        int unit = beside ? TypedValue.COMPLEX_UNIT_SP : TypedValue.COMPLEX_UNIT_DIP;
        float text = beside ? dateSp : pillT;
        v.setTextViewTextSize(R.id.date, unit, text);
        if (!beside) {
            v.setViewLayoutHeight(R.id.line, lineH, TypedValue.COMPLEX_UNIT_DIP);
            v.setViewVisibility(R.id.rule1, s.weather.known() ? View.VISIBLE : View.GONE);
            v.setViewVisibility(R.id.rule2, slot ? View.VISIBLE : View.GONE);
        }
        v.setOnClickPendingIntent(R.id.date, Taps.today(c, s.now));

        Prefs p = new Prefs(c);
        v.setViewVisibility(R.id.weather, s.weather.known() ? View.VISIBLE : View.GONE);
        if (s.weather.known()) {
            v.setImageViewResource(R.id.wx, s.weather.icon());
            v.setTextViewText(R.id.temp, s.weather.degrees(s.fahrenheit));
            v.setTextViewTextSize(R.id.temp, unit, text);
            v.setContentDescription(R.id.weather, s.weather.words() + ", " + s.weather.degrees(s.fahrenheit));
            v.setOnClickPendingIntent(R.id.weather, Taps.weather(c, p));
        }
        v.setViewVisibility(R.id.alarm, slot ? View.VISIBLE : View.GONE);
        if (slot) {
            v.setImageViewResource(R.id.slot_icon, first.icon);
            v.setTextViewText(R.id.alarm_time, first.slot);
            v.setTextViewTextSize(R.id.alarm_time, unit, text);
            v.setContentDescription(R.id.alarm, first.title + ", " + first.slot);
            if (first.open != null) v.setOnClickPendingIntent(R.id.alarm, first.open);
        }

        v.removeAllViews(R.id.cards);
        if (beside && first != null) {
            v.addView(R.id.cards, card(c, s, first, s.dark ? R.layout.w_card_dark : R.layout.w_card, first.sub));
        } else if (!beside && s.cards.size() > 1 && h - 8 - lineH - size * tall >= chipH) {
            v.addView(R.id.cards, card(c, s, s.cards.get(1), s.dark ? R.layout.w_chip_dark : R.layout.w_chip, s.cards.get(1).brief));
        }
        if (!beside) {
            try {
                v.setTextViewText(R.id.data, data(c, p, s, font, v));
            } catch (org.json.JSONException e) {
                Log.w("Glance", e);
            }
        }
        return v;
    }

    private static final int[] HITS = {R.id.h0, R.id.h1, R.id.h2, R.id.h3, R.id.h4, R.id.h5, R.id.h6, R.id.h7, R.id.h8, R.id.h9,
            R.id.h10, R.id.h11, R.id.h12, R.id.h13, R.id.h14, R.id.h15, R.id.h16, R.id.h17, R.id.h18, R.id.h19, R.id.h20,
            R.id.h21, R.id.h22, R.id.h23, R.id.h24, R.id.h25, R.id.h26, R.id.h27};

    /** Hands out the hidden views whose clicks open things. */
    private static final class Hits {
        final RemoteViews v;
        int n;
        Hits(RemoteViews v) { this.v = v; }
        int add(PendingIntent t) {
            if (t == null || n >= HITS.length) return -1;
            v.setOnClickPendingIntent(HITS[n], t);
            return n++;
        }
    }

    /** Everything Panel.java shows, for the launcher. Pictures go by name: their numbers change with each build. */
    private static String data(Context c, Prefs p, State s, float font, RemoteViews v) throws org.json.JSONException {
        Hits hits = new Hits(v);
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("v", Panel.FORMAT).put("font", font).put("dark", s.dark);
        o.put("dateHit", hits.add(Taps.today(c, s.now)));
        if (s.zone != null) o.put("zone", s.zone);
        if (s.weather.known()) {
            org.json.JSONArray steps = new org.json.JSONArray();
            int last = -1;
            boolean days = false;
            for (Weather.Step k : s.weather.steps) {
                java.time.ZonedDateTime at = java.time.Instant.ofEpochMilli(k.at).atZone(ZoneId.systemDefault());
                String name = at.format(java.time.format.DateTimeFormatter.ofPattern("EEE", Locale.getDefault()));
                boolean fresh = k.wholeDay ? !days : last >= 0 && at.getDayOfYear() != last; // a line before a new day
                days = k.wholeDay;
                last = at.getDayOfYear();
                String t = Weather.round(k.high, s.fahrenheit) + (k.wholeDay ? "/" + Weather.round(k.low, s.fahrenheit) : "") + "°";
                steps.put(new org.json.JSONArray().put(k.wholeDay || fresh ? name : hour(k.at)).put(name(c, k.icon)).put(t)
                        .put(k.wholeDay ? 1 : 0).put(fresh ? 1 : 0));
            }
            o.put("wx", new org.json.JSONObject().put("icon", name(c, s.weather.icon())).put("text", s.weather.degrees(s.fahrenheit))
                    .put("words", s.weather.words()).put("hit", hits.add(Taps.weather(c, p))).put("steps", steps));
        }
        org.json.JSONArray items = new org.json.JSONArray(), agenda = new org.json.JSONArray();
        for (Card k : s.cards.subList(0, Math.min(6, s.cards.size()))) {
            org.json.JSONObject i = new org.json.JSONObject().put("icon", name(c, k.icon)).put("title", k.title).put("slot", k.slot)
                    .put("brief", k.brief).put("sub", k.sub).put("at", k.at).put("hit", hits.add(k.open));
            if (k.act != null && k.actIcon != 0) {
                i.put("act", name(c, k.actIcon)).put("actWords", c.getString(k.actLabel)).put("actHit", hits.add(k.act)).put("dismiss", k.dismiss);
            }
            items.put(i);
        }
        for (Card k : s.agenda.subList(0, Math.min(12, s.agenda.size()))) {
            agenda.put(new org.json.JSONArray().put(k.day).put(k.title).put(k.time).put(hits.add(k.open)));
        }
        return o.put("items", items).put("agenda", agenda).toString();
    }

    private static String name(Context c, int id) { return c.getResources().getResourceEntryName(id); }

    /**
     * An id for the root view that is new after each install. With the same id a launcher keeps the views of the version
     * before the update and inflates everything added to them from that version's resources.
     */
    private static int build(Context c) {
        try {
            long at = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime;
            return (int) (at / 1000 % 0x3fffffff) + 1;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return 1;
        }
    }

    /** The text size (dp) with which the pill is exactly as wide as the room for it. */
    private static float pillText(Context c, State s, float room, boolean slot) {
        android.text.TextPaint p = new android.text.TextPaint();
        p.setTypeface(android.graphics.Typeface.create("roboto-flex", android.graphics.Typeface.NORMAL));
        p.setFontVariationSettings("'wght' 500, 'opsz' 20");
        p.setTextSize(100);
        java.util.TimeZone zone = java.util.TimeZone.getTimeZone(s.zone == null ? ZoneId.systemDefault() : ZoneId.of(s.zone));
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEMMMd"), Locale.getDefault());
        f.setTimeZone(zone);
        String texts = f.format(new Date(s.now));
        float fixed = 10 + 26; // the paddings, rules and icons of w_main
        if (s.weather.known()) {
            texts += s.weather.degrees(s.fahrenheit);
            fixed += 1.2f + 26 + 24 + 5.5f;
        }
        if (slot) {
            texts += s.cards.get(0).slot;
            fixed += 1.2f + 26 + 19 + 6.5f;
        }
        return Math.max(9, (room - fixed) / (p.measureText(texts) / 100 * 1.04f)); // Google Sans Flex may run a little wider
    }

    private static boolean fourDigits(Context c, State s) {
        int hour = java.time.Instant.ofEpochMilli(s.now).atZone(s.zone == null ? ZoneId.systemDefault() : ZoneId.of(s.zone)).getHour();
        return DateFormat.is24HourFormat(c) ? hour >= 10 : hour % 12 == 0 || hour % 12 >= 10;
    }

    private static RemoteViews card(Context c, State s, Card k, int layout, String sub) {
        RemoteViews v = new RemoteViews(c.getPackageName(), layout);
        v.setImageViewResource(R.id.icon, k.icon);
        v.setTextViewText(R.id.title, k.title);
        v.setTextViewText(R.id.sub, sub);
        v.setViewVisibility(R.id.sub, sub.isEmpty() ? View.GONE : View.VISIBLE);
        if (k.open != null) v.setOnClickPendingIntent(R.id.card, k.open);
        return v;
    }
}
