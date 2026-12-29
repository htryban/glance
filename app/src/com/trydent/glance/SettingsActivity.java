package com.trydent.glance;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CalendarContract.Calendars;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/** A live preview, the three permissions, and the few choices there are. Also opened by long-pressing the widget. */
public class SettingsActivity extends Activity {
    private Prefs p;
    private float dp;
    private FrameLayout preview;
    private LinearLayout list;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        p = new Prefs(this);
        int id = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0);
        if (id != 0) setResult(RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id));

        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * dp);
        l.setPadding(pad, pad, pad, pad);
        preview = new FrameLayout(this);
        preview.setBackgroundResource(R.drawable.preview_bg);
        l.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.round(170 * dp)));
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        l.addView(list);
        ScrollView sv = new ScrollView(this);
        sv.setFitsSystemWindows(true);
        sv.addView(l);
        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        fill();
        Jobs.schedule(this);
        if (Weather.fetchedAt(p) == 0) new Thread(() -> {
            if (Weather.fetch(this, p)) runOnUiThread(this::changed);
        }).start();
    }

    private void changed() {
        Updater.refresh(this);
        fill();
    }

    private boolean has(String perm) { return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED; }

    private void fill() {
        preview.removeAllViews();
        float w = getResources().getConfiguration().screenWidthDp - 40, h = 170;
        preview.addView(PreviewActivity.show(this, Updater.gather(this, new Clock(System.currentTimeMillis())), w, h, false));
        list.removeAllViews();

        AppWidgetManager m = AppWidgetManager.getInstance(this);
        ComponentName widget = new ComponentName(this, GlanceWidget.class);
        if (m.getAppWidgetIds(widget).length == 0 && m.isRequestPinAppWidgetSupported()) {
            Button add = new Button(this);
            add.setText(R.string.add_widget);
            add.setAllCaps(false);
            add.setOnClickListener(v -> m.requestPinAppWidget(widget, null, null));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.round(56 * dp));
            lp.topMargin = Math.round(12 * dp);
            list.addView(add, lp);
        }

        head(R.string.access);
        boolean cal = has(Manifest.permission.READ_CALENDAR);
        row(R.string.calendar, getString(cal ? R.string.on : R.string.off), v -> ask(cal, Manifest.permission.READ_CALENDAR));
        boolean loc = has(Manifest.permission.ACCESS_COARSE_LOCATION), always = has(Manifest.permission.ACCESS_BACKGROUND_LOCATION);
        row(R.string.location, getString(!loc ? R.string.off : always ? R.string.on : R.string.partly) + "\n" + getString(R.string.location_sum),
                v -> ask(loc && always, loc ? Manifest.permission.ACCESS_BACKGROUND_LOCATION : Manifest.permission.ACCESS_COARSE_LOCATION));
        ComponentName listener = new ComponentName(this, Notices.class);
        boolean notes = getSystemService(NotificationManager.class).isNotificationListenerAccessGranted(listener);
        row(R.string.notices, getString(notes ? R.string.on : R.string.off) + "\n" + getString(R.string.notices_sum),
                v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener.flattenToString())));

        head(R.string.show);
        if (cal) calendars();
        choice(R.string.ahead, new String[] {"2 hours", "6 hours", "12 hours", "All day"},
                new Integer[] {2, 6, 12, 24}, Math.min(24, p.aheadHours()), "ahead");
        toggle(R.string.alarm_toggle, p.alarm(), "alarm");
        toggle(R.string.rain, p.rain(), "rain");

        head(R.string.look);
        choice(R.string.size, new String[] {"Small", "Normal", "Large", "Largest"}, new Integer[] {87, 100, 115, 130},
                Math.round(p.scale() * 100), "scale");
        choice(R.string.clock_font, new String[] {"Moto", "Pixel"}, new String[] {"moto", "pixel"}, p.clockFont(), "clock_font");
        choice(R.string.color, new String[] {"By wallpaper", "White", "Dark"}, new String[] {"auto", "white", "dark"}, p.color(), "color");
        choice(R.string.units, new String[] {"By region", "°F", "°C"}, new String[] {"auto", "f", "c"}, p.units(), "units");
        weatherApps();
        TextView t = note(getString(R.string.credits));
        t.setPadding(0, Math.round(16 * dp), 0, 0);
        list.addView(t);
    }

    private void ask(boolean granted, String perm) {
        if (granted) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        } else {
            requestPermissions(new String[] {perm}, 1);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (has(Manifest.permission.ACCESS_COARSE_LOCATION)) Jobs.weatherNow(this);
        changed();
    }

    private void calendars() {
        List<String> ids = new ArrayList<>(), names = new ArrayList<>();
        try (Cursor c = getContentResolver().query(Calendars.CONTENT_URI, new String[] {Calendars._ID,
                Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME}, Calendars.VISIBLE + "=1", null, Calendars.ACCOUNT_NAME)) {
            while (c != null && c.moveToNext()) {
                ids.add(c.getString(0));
                String name = c.getString(1), account = c.getString(2);
                names.add(name == null || name.equals(account) ? account : name + "\n" + account);
            }
        }
        Set<String> hidden = p.hidden();
        boolean[] on = new boolean[ids.size()];
        int count = 0;
        for (int i = 0; i < on.length; i++) if (on[i] = !hidden.contains(ids.get(i))) count++;
        row(R.string.calendars, count == on.length ? getString(R.string.calendars_all) : getString(R.string.calendars_some, count, on.length),
                v -> new AlertDialog.Builder(this).setTitle(R.string.calendars)
                        .setMultiChoiceItems(names.toArray(new String[0]), on, (d, i, x) -> {
                            if (x) hidden.remove(ids.get(i)); else hidden.add(ids.get(i));
                        })
                        .setPositiveButton(android.R.string.ok, (d, i) -> {
                            p.p.edit().putStringSet("hidden", hidden).apply();
                            changed();
                        }).show());
    }

    private void weatherApps() {
        List<String> names = new ArrayList<>(), pkgs = new ArrayList<>();
        names.add(getString(R.string.google_weather));
        pkgs.add("");
        PackageManager pm = getPackageManager();
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            String pkg = r.activityInfo.packageName, name = r.loadLabel(pm).toString();
            if ((pkg + name).toLowerCase(Locale.ROOT).contains("weather") && !pkgs.contains(pkg)) {
                names.add(name);
                pkgs.add(pkg);
            }
        }
        choice(R.string.weather_app, names.toArray(new String[0]), pkgs.toArray(new String[0]), p.weatherApp(), "weather_app");
    }

    private void head(int title) {
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(14);
        t.setAccessibilityHeading(true);
        TypedValue c = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.colorAccent, c, true);
        t.setTextColor(c.resourceId != 0 ? getColor(c.resourceId) : c.data);
        t.setPadding(0, Math.round(20 * dp), 0, Math.round(4 * dp));
        list.addView(t);
    }

    private void toggle(int title, boolean on, String key) {
        Switch s = new Switch(this);
        s.setText(title);
        s.setTextSize(17);
        s.setMinHeight(Math.round(56 * dp));
        s.setChecked(on);
        s.setOnCheckedChangeListener((b, v) -> { p.put(key, v); changed(); });
        list.addView(s, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void choice(int title, String[] names, Object[] values, Object now, String key) {
        int sel = -1;
        for (int i = 0; i < values.length; i++) if (values[i].equals(now)) sel = i;
        int checked = sel;
        row(title, checked < 0 ? String.valueOf(now) : names[checked], v -> new AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(names, checked, (d, i) -> { p.put(key, values[i]); d.dismiss(); changed(); }).show());
    }

    private void row(int title, String sum, Consumer<View> tap) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Math.round(64 * dp));
        TypedValue bg = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, bg, true);
        row.setBackgroundResource(bg.resourceId);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(17);
        t.setTextColor(new Switch(this).getTextColors());
        row.addView(t);
        row.addView(note(sum));
        row.setOnClickListener(tap::accept);
        list.addView(row);
    }

    private TextView note(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(14);
        t.setAlpha(0.8f);
        t.setPadding(0, Math.round(2 * dp), 0, Math.round(4 * dp));
        return t;
    }
}
