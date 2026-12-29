package com.trydent.glance;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.AlarmClock;
import android.provider.CalendarContract;

/** Everything a tap on the widget can open. */
final class Taps {
    private static final int FLAGS = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    static final String GOOGLE = "com.google.android.googlequicksearchbox";

    private Taps() {}

    static PendingIntent activity(Context c, Intent i, int code) {
        return PendingIntent.getActivity(c, code, i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS);
    }

    static PendingIntent broadcast(Context c, String action, String data) {
        return PendingIntent.getBroadcast(c, 0, new Intent(c, Events.class).setAction(action).setData(Uri.parse("card:" + Uri.encode(data))), FLAGS);
    }

    /** Aims the intent at {@code pkg} when that app takes it, so no chooser comes up. */
    static Intent prefer(Context c, Intent i, String pkg) {
        Intent aimed = new Intent(i).setPackage(pkg);
        return c.getPackageManager().resolveActivity(aimed, 0) != null ? aimed : i;
    }

    static PendingIntent clock(Context c) {
        return activity(c, new Intent(AlarmClock.ACTION_SHOW_ALARMS), 1);
    }

    static PendingIntent today(Context c, long now) {
        Uri u = CalendarContract.CONTENT_URI.buildUpon().appendPath("time").appendPath(Long.toString(now)).build();
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(u, "time/epoch");
        return activity(c, prefer(c, i, "com.google.android.calendar"), 2);
    }

    static PendingIntent weather(Context c, Prefs p) {
        Intent app = p.weatherApp().isEmpty() ? null : c.getPackageManager().getLaunchIntentForPackage(p.weatherApp());
        if (app == null) app = prefer(c, new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/gaweather")), GOOGLE);
        return activity(c, app, 3);
    }

    static PendingIntent app(Context c, String pkg) {
        Intent i = c.getPackageManager().getLaunchIntentForPackage(pkg);
        return i == null ? null : activity(c, i, 4);
    }
}
