package com.trydent.glance;

import android.app.Activity;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.os.Bundle;
import android.util.SizeF;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/** Test page (adb only): the widget at several sizes, with made-up or real data. */
public class PreviewActivity extends Activity {
    /** Tests only: another tag (weight, spacing) and a made-up time for the clock. */
    private static String clockTag, clockText;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (getIntent().getBooleanExtra("live", false)) { // the made-up day on the real home screen, until the next redraw
            AppWidgetManager m = AppWidgetManager.getInstance(this);
            Updater.show(this, m, m.getAppWidgetIds(new ComponentName(this, GlanceWidget.class)), sample());
            finish();
            return;
        }
        float dp = getResources().getDisplayMetrics().density;
        boolean real = getIntent().getBooleanExtra("real", false), font = getIntent().getBooleanExtra("font", true);
        if (getIntent().getBooleanExtra("recycle", false)) recycle();
        long at = getIntent().getLongExtra("at", System.currentTimeMillis()); // pretend it is this time
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(0, Math.round(40 * dp), 0, 0);
        new AppWidgetHost(this, 7).deleteHost(); // the last test's widget
        if (getIntent().getBooleanExtra("host", false)) host(l, dp);
        String[] sizes = (getIntent().hasExtra("sizes") ? getIntent().getStringExtra("sizes") : "380x200,380x95,380x320,200x200").split(",");
        String[] tags = getIntent().hasExtra("tags") ? getIntent().getStringExtra("tags").split(",") : new String[1];
        String[] times = getIntent().hasExtra("times") ? getIntent().getStringExtra("times").split(",") : new String[1];
        for (int n = 0; n < Math.max(sizes.length, Math.max(tags.length, times.length)); n++) {
            String z = sizes[n % sizes.length];
            clockTag = tags[n % tags.length];
            clockText = times[n % times.length];
            String[] wh = z.split("x");
            int w = Integer.parseInt(wh[0]), h = Integer.parseInt(wh[1]);
            Updater.State s = real ? Updater.gather(this, new Clock(at)) : sample();
            if (getIntent().hasExtra("scale")) s.scale = getIntent().getIntExtra("scale", 100) / 100f;
            if (getIntent().hasExtra("dark")) s.dark = getIntent().getBooleanExtra("dark", false);
            if (getIntent().hasExtra("zone")) s.zone = getIntent().getStringExtra("zone");
            FrameLayout box = new FrameLayout(this);
            box.setBackgroundResource(R.drawable.preview_bg);
            box.addView(show(this, s, w, h, font));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.round(w * dp), Math.round(h * dp));
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            lp.bottomMargin = Math.round(10 * dp);
            l.addView(box, lp);
        }
        clockTag = clockText = null;
        ScrollView sv = new ScrollView(this);
        sv.addView(l);
        setContentView(sv);
    }

    /** Logs whether a host would keep the views of one build when the next one's update comes in. */
    private void recycle() {
        for (int kind = 0; kind < 4; kind++) {
            android.widget.RemoteViews a = root(1111, kind), b = root(2222, kind);
            View v = a.apply(this, new FrameLayout(this));
            String again = "reused", next = "reused";
            try { a.reapply(this, v); } catch (RuntimeException e) { again = "rebuilt"; }
            try { b.reapply(this, v); } catch (RuntimeException e) { next = "rebuilt"; }
            android.util.Log.i("Glance", "recycle " + (kind % 2 == 1 ? "map" : "single") + (kind > 1 ? "+parcel" : "")
                    + ": root id " + v.getId() + ", same build " + again + ", next build " + next);
        }
    }

    private android.widget.RemoteViews root(int id, int kind) {
        android.widget.RemoteViews r = new android.widget.RemoteViews(getPackageName(), R.layout.w_main, id);
        if (kind % 2 == 1) r = new android.widget.RemoteViews(java.util.Map.of(new SizeF(359, 159), r,
                new SizeF(359, 235), new android.widget.RemoteViews(getPackageName(), R.layout.w_main, id)));
        if (kind < 2) return r;
        android.os.Parcel p = android.os.Parcel.obtain();
        r.writeToParcel(p, 0);
        p.setDataPosition(0);
        return new android.widget.RemoteViews(p);
    }

    /** The widget as a launcher holds it: through the system, at its reported size. Needs "cmd appwidget grantbind". */
    private void host(LinearLayout l, float dp) {
        AppWidgetManager m = AppWidgetManager.getInstance(this);
        AppWidgetHost h = new AppWidgetHost(this, 7);
        int id = h.allocateAppWidgetId();
        if (!m.bindAppWidgetIdIfAllowed(id, new ComponentName(this, GlanceWidget.class))) return;
        AppWidgetHostView v = h.createView(this, id, m.getAppWidgetInfo(id));
        FrameLayout box = new FrameLayout(this);
        box.setBackgroundResource(R.drawable.preview_bg);
        box.addView(v);
        l.addView(box, new LinearLayout.LayoutParams(Math.round(380 * dp), Math.round(230 * dp)));
        v.updateAppWidgetSize(new Bundle(), List.of(new SizeF(380, 230)));
        h.startListening();
    }

    static View show(Activity a, Updater.State s, float w, float h, boolean font) {
        FrameLayout parent = new FrameLayout(a);
        View v = Updater.views(a, s, w, h).apply(a, parent);
        if (font) dress(v);
        return v;
    }

    private static void dress(View v) {
        if (v instanceof android.widget.TextClock && v.getId() == R.id.clock) {
            if (clockTag != null) v.setTag(clockTag);
            if (clockText != null) ((android.widget.TextClock) v).setFormat12Hour("'" + clockText + "'");
        }
        if (v instanceof TextView && v.getTag() instanceof String) Fonts.dress((TextView) v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) dress(((ViewGroup) v).getChildAt(i));
    }

    private Updater.State sample() {
        Updater.State s = new Updater.State();
        s.now = System.currentTimeMillis();
        s.fahrenheit = true;
        s.weather.temp = 13.9;
        s.weather.code = 2;
        long hour = 3_600_000L, top = s.now / hour * hour;
        for (int i = 1; i <= 30; i++) s.weather.steps.add(new Weather.Step(top + i * hour, false, i % 7 == 3 ? R.drawable.wx_rain : R.drawable.wx_cloudy, i % 9, 0));
        for (int i = 2; i <= 6; i++) s.weather.steps.add(new Weather.Step(top + i * 24 * hour, true, R.drawable.wx_partly_day, 6, -2));
        card(s, R.drawable.ic_event, "Dentist", "in 26 min", "in 26 min", "In 26 min · 4:00 – 4:45 PM · Main St").actIcon = R.drawable.ic_directions;
        Card d = card(s, R.drawable.ic_package, "Package arriving today", "today", "", "Your order is out for delivery");
        d.actIcon = R.drawable.ic_close;
        d.dismiss = true;
        card(s, R.drawable.ic_umbrella, "Rain", "8 PM", "around 8 PM", "60% chance around 8 PM");
        card(s, R.drawable.ic_event, "Dinner with Sam at Blue Door Cafe", "9:30 PM", "9:30 PM", "9:30 – 11 PM");
        int n = getIntent().getIntExtra("items", 4);
        s.cards = new java.util.ArrayList<>(s.cards.subList(0, n));
        String[][] all = {{"Today", "Dentist", "4:00 PM"}, {"Today", "Dinner with Sam at Blue Door Cafe", "9:30 PM"}, {"Tomorrow", "Team standup", "9:30 AM"},
                {"Tomorrow", "Lunch with Alex", "12:15 PM"}, {"Tomorrow", "Pick up skis", "5:30 PM"}};
        for (String[] a : all) {
            Card k = new Card(R.drawable.ic_event, a[1], "", 0);
            k.day = a[0];
            k.time = a[2];
            k.open = Taps.today(this, s.now);
            if (s.agenda.size() <= n) s.agenda.add(k);
        }
        return s;
    }

    private Card card(Updater.State s, int icon, String title, String slot, String brief, String sub) {
        Card k = new Card(icon, title, sub, 0);
        k.slot = slot;
        k.brief = brief;
        k.open = k.act = Taps.clock(this);
        k.actLabel = R.string.directions;
        s.cards.add(k);
        return k;
    }
}
