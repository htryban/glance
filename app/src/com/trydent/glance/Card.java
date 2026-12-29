package com.trydent.glance;

import android.app.PendingIntent;

/** One line of "what's next": an icon, a title, a second line, and what a tap does. */
final class Card {
    int icon;
    String title = "";
    String sub = "";
    /** The time alone, for the one-line form. */
    String brief = "";
    PendingIntent open;
    /** Optional button at the end of the line; 0 = none. */
    int actIcon;
    int actLabel;
    PendingIntent act;
    /** What matters most, 0 first: due within the hour, a delivery today, rain or snow, later today, the alarm. */
    int rank = 3;
    /** A few letters for the bar: "in 26 min", "today". */
    String slot = "";
    /** For the calendar list: "Today" or "Tomorrow", and the time there. */
    String day = "", time = "";
    /** Counted down to in the opened bar when set. */
    long at;
    /** The button removes it. */
    boolean dismiss;
    /** Smaller comes first among equals. */
    long order;

    Card(int icon, String title, String sub, long order) {
        this.icon = icon;
        this.title = title;
        this.sub = sub;
        this.order = order;
    }
}
