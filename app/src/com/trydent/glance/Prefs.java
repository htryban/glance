package com.trydent.glance;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Settings and the few cached values, all in one private file. */
final class Prefs {
    final SharedPreferences p;

    Prefs(Context c) { p = c.getSharedPreferences("glance", Context.MODE_PRIVATE); }

    /** Calendars switched off here; new calendars show by themselves. */
    Set<String> hidden() { return new HashSet<>(p.getStringSet("hidden", Collections.emptySet())); }
    int aheadHours() { return p.getInt("ahead", 24); }
    float scale() { return p.getInt("scale", 100) / 100f; }
    boolean alarm() { return p.getBoolean("alarm", true); }
    boolean rain() { return p.getBoolean("rain", true); }
    /** auto | white | dark */
    String color() { return p.getString("color", "auto"); }
    /** moto (Motorola's rounded clock digits) | pixel (Google Sans Flex) */
    String clockFont() { return p.getString("clock_font", "moto"); }
    /** auto | f | c */
    String units() { return p.getString("units", "auto"); }
    boolean fahrenheit() {
        String u = units();
        return u.equals("auto") ? "US".equals(Locale.getDefault().getCountry()) : u.equals("f");
    }
    /** Package that the weather opens; empty = Google Weather. */
    String weatherApp() { return p.getString("weather_app", ""); }

    void put(String k, Object v) {
        SharedPreferences.Editor e = p.edit();
        if (v instanceof Boolean) e.putBoolean(k, (Boolean) v);
        else if (v instanceof Integer) e.putInt(k, (Integer) v);
        else e.putString(k, (String) v);
        e.apply();
    }
}
