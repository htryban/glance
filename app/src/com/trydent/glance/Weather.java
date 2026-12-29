package com.trydent.glance;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.CancellationSignal;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Open-Meteo forecast (no key, no account), cached so the widget stays right for hours without a connection. */
final class Weather {
    private static final long HOUR = 3_600_000L;
    /** Celsius; NaN when unknown. */
    double temp = Double.NaN;
    int code;
    boolean day = true;
    /** The next hour that brings rain or snow, 0 when none is expected (or it is already falling). */
    long wetAt;
    int wetCode;
    int wetChance;

    /** One column of the forecast that opens in the bar. */
    static final class Step {
        final long at;
        final boolean wholeDay;
        final int icon;
        final double high, low;
        Step(long at, boolean wholeDay, int icon, double high, double low) {
            this.at = at;
            this.wholeDay = wholeDay;
            this.icon = icon;
            this.high = high;
            this.low = low;
        }
    }

    /** Hour by hour to the end of tomorrow, then day by day. */
    final java.util.List<Step> steps = new java.util.ArrayList<>();

    boolean known() { return !Double.isNaN(temp); }

    static long fetchedAt(Prefs p) { return p.p.getLong("wx_at", 0); }

    /** The weather for {@code now} out of the cached forecast: the measured value while fresh, then the hourly one. */
    static Weather read(Prefs p, long now) {
        Weather w = new Weather();
        String s = p.p.getString("wx", null);
        if (s == null) return w;
        try {
            JSONObject o = new JSONObject(s);
            JSONObject h = o.getJSONObject("hourly");
            JSONArray time = h.getJSONArray("time"), temp = h.getJSONArray("temperature_2m"),
                    code = h.getJSONArray("weather_code"), day = h.getJSONArray("is_day"),
                    chance = h.getJSONArray("precipitation_probability");
            java.time.ZoneId zone = java.time.ZoneId.systemDefault();
            long later = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli();
            for (int k = 0; k < time.length(); k++) {
                long t = time.getLong(k) * 1000;
                if (t > now && t < later && !temp.isNull(k)) {
                    w.steps.add(new Step(t, false, icon(code.getInt(k), day.getInt(k) == 1), temp.getDouble(k), 0));
                }
            }
            JSONObject d = o.optJSONObject("daily");
            for (int k = 0; d != null && k < d.getJSONArray("time").length(); k++) {
                long t = d.getJSONArray("time").getLong(k) * 1000;
                // Noon: the forecast's midnight may be another zone's evening before.
                if (t >= later - 6 * HOUR && !d.getJSONArray("temperature_2m_max").isNull(k)) {
                    w.steps.add(new Step(t + 12 * HOUR, true, icon(d.getJSONArray("weather_code").getInt(k), true),
                            d.getJSONArray("temperature_2m_max").getDouble(k), d.getJSONArray("temperature_2m_min").getDouble(k)));
                }
            }
            int i = -1;
            for (int k = 0; k < time.length(); k++) if (time.getLong(k) * 1000 <= now) i = k;
            if (i < 0 || now - time.getLong(i) * 1000 >= HOUR) return w;
            JSONObject c = o.getJSONObject("current");
            boolean fresh = Math.abs(now - c.getLong("time") * 1000) < HOUR;
            w.temp = fresh ? c.getDouble("temperature_2m") : temp.getDouble(i);
            w.code = fresh ? c.getInt("weather_code") : code.getInt(i);
            w.day = (fresh ? c.getInt("is_day") : day.getInt(i)) == 1;
            if (!wet(w.code)) {
                for (int k = i + 1; k < time.length() && k <= i + 6; k++) {
                    if (wet(code.getInt(k)) && chance.optInt(k) >= 50) {
                        w.wetAt = time.getLong(k) * 1000;
                        w.wetCode = code.getInt(k);
                        w.wetChance = chance.optInt(k);
                        break;
                    }
                }
            }
        } catch (JSONException e) {
            Log.w("Glance", "bad cached forecast", e);
        }
        return w;
    }

    static boolean wet(int code) { return code >= 51; }

    static boolean snow(int code) { return code >= 71 && code <= 77 || code == 85 || code == 86; }

    /** WMO weather codes to pictures. */
    int icon() { return icon(code, day); }

    private static int icon(int code, boolean day) {
        if (code <= 1) return day ? R.drawable.wx_clear_day : R.drawable.wx_clear_night;
        if (code == 2) return day ? R.drawable.wx_partly_day : R.drawable.wx_partly_night;
        if (code == 3) return R.drawable.wx_cloudy;
        if (code <= 48) return R.drawable.wx_fog;
        if (code == 56 || code == 57 || code == 66 || code == 67) return R.drawable.wx_sleet;
        if (code <= 55) return R.drawable.wx_drizzle;
        if (snow(code)) return R.drawable.wx_snow;
        if (code >= 95) return R.drawable.wx_storm;
        return R.drawable.wx_rain;
    }

    String words() {
        if (code == 0) return day ? "Sunny" : "Clear";
        if (code == 1) return "Mostly clear";
        if (code == 2) return "Partly cloudy";
        if (code == 3) return "Cloudy";
        if (code <= 48) return "Fog";
        if (code == 56 || code == 57 || code == 66 || code == 67) return "Freezing rain";
        if (code <= 55) return "Drizzle";
        if (snow(code)) return "Snow";
        if (code >= 95) return "Thunderstorm";
        return "Rain";
    }

    static long round(double celsius, boolean fahrenheit) { return Math.round(fahrenheit ? celsius * 9 / 5 + 32 : celsius); }

    String degrees(boolean fahrenheit) {
        return round(temp, fahrenheit) + (fahrenheit ? "°F" : "°C");
    }

    /** Blocking. Returns false when there is no place or no connection; the old forecast then stays. */
    static boolean fetch(Context c, Prefs p) {
        double[] at = place(c, p);
        if (at == null) return false;
        HttpURLConnection h = null;
        try {
            URL u = new URL(String.format(Locale.ROOT, "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f"
                    + "&current=temperature_2m,weather_code,is_day"
                    + "&hourly=temperature_2m,weather_code,is_day,precipitation_probability"
                    + "&daily=weather_code,temperature_2m_max,temperature_2m_min"
                    + "&timeformat=unixtime&timezone=auto&forecast_days=7&forecast_hours=48&past_hours=1", at[0], at[1]));
            h = (HttpURLConnection) u.openConnection();
            h.setConnectTimeout(15000);
            h.setReadTimeout(15000);
            h.setRequestProperty("User-Agent", "WeatherWidget/1.0"); // the default one names the phone model
            if (h.getResponseCode() != 200) throw new IOException("HTTP " + h.getResponseCode());
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try (InputStream in = h.getInputStream()) { in.transferTo(b); }
            String s = b.toString("UTF-8");
            new JSONObject(s).getJSONObject("hourly").getJSONArray("time"); // throws unless it is a forecast
            p.p.edit().putString("wx", s).putLong("wx_at", System.currentTimeMillis()).apply();
            return true;
        } catch (IOException | JSONException e) {
            Log.w("Glance", "forecast failed: " + e);
            return false;
        } finally {
            if (h != null) h.disconnect();
        }
    }

    /** Rounded to about 1 km. The last known place is kept for when location is off. */
    private static double[] place(Context c, Prefs p) {
        Location best = null;
        if (c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            LocationManager lm = c.getSystemService(LocationManager.class);
            try {
                for (String name : lm.getProviders(true)) {
                    Location l = lm.getLastKnownLocation(name);
                    if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
                }
                if (best == null || System.currentTimeMillis() - best.getTime() > HOUR) {
                    Location now = current(c, lm);
                    if (now != null) best = now;
                }
            } catch (SecurityException e) {
                Log.w("Glance", "no location: " + e);
            }
        }
        if (best != null) {
            p.p.edit().putFloat("lat", (float) best.getLatitude()).putFloat("lon", (float) best.getLongitude()).apply();
            return new double[] {best.getLatitude(), best.getLongitude()};
        }
        if (!p.p.contains("lat")) return null;
        return new double[] {p.p.getFloat("lat", 0), p.p.getFloat("lon", 0)};
    }

    private static Location current(Context c, LocationManager lm) {
        String name = lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) ? LocationManager.FUSED_PROVIDER
                : lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ? LocationManager.NETWORK_PROVIDER : null;
        if (name == null) return null;
        Location[] out = new Location[1];
        CountDownLatch done = new CountDownLatch(1);
        CancellationSignal cancel = new CancellationSignal();
        lm.getCurrentLocation(name, cancel, Runnable::run, l -> { out[0] = l; done.countDown(); });
        try {
            if (!done.await(20, TimeUnit.SECONDS)) cancel.cancel();
        } catch (InterruptedException e) {
            cancel.cancel();
        }
        return out[0];
    }
}
