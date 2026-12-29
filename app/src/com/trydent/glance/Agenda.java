package com.trydent.glance;

import android.Manifest;
import android.app.PendingIntent;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Instances;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.util.Log;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The phone's own calendar database: every synced account, including the trips Gmail adds by itself. */
final class Agenda {
    private static final long MIN = 60_000L, HOUR = 60 * MIN;
    private static final String CALENDAR = "com.google.android.calendar";
    private static final Pattern CALL = Pattern.compile(
            "https://(?:meet\\.google\\.com/[a-z-]+|[\\w.-]*zoom\\.us/j/[^\\s\"<>]+|teams\\.(?:microsoft|live)\\.com/[^\\s\"<>]+|[\\w.-]*webex\\.com/[^\\s\"<>]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern FLIGHT = Pattern.compile("^flight\\b|\\bflight to\\b|\\([A-Z0-9]{2} ?\\d{1,4}\\)");

    private Agenda() {}

    /** Fills {@code all} with the events of today and tomorrow, and returns those of today that lie within the look-ahead. */
    static List<Card> cards(Context c, Prefs p, long now, Clock next, List<Card> all) {
        List<Card> out = new ArrayList<>();
        if (c.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return out;
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        long ahead = now + p.aheadHours() * HOUR, until = today.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli() - 1;
        next.at(ahead);
        // "Today" and "Tomorrow" change at midnight.
        next.at(Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli());
        Uri.Builder u = Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(u, now - 24 * HOUR); // all-day events are kept in UTC
        ContentUris.appendId(u, until + 24 * HOUR);
        Set<String> hidden = p.hidden(), seen = new HashSet<>();
        String[] cols = {Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY,
                Instances.EVENT_LOCATION, Instances.DESCRIPTION, Instances.CALENDAR_ID};
        String where = Instances.VISIBLE + "=1 AND " + Instances.SELF_ATTENDEE_STATUS + "!="
                + CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED + " AND (" + Instances.STATUS + " IS NULL OR "
                + Instances.STATUS + "!=" + CalendarContract.Events.STATUS_CANCELED + ")";
        try (Cursor q = c.getContentResolver().query(u.build(), cols, where, null, Instances.BEGIN)) {
            while (q != null && q.moveToNext()) {
                if (hidden.contains(q.getString(7))) continue;
                String title = q.getString(1);
                if (title == null || title.isBlank()) title = "(No title)";
                long begin = q.getLong(2), end = q.getLong(3);
                boolean allDay = q.getInt(4) == 1;
                if (!seen.add(title.toLowerCase(Locale.ROOT) + begin)) continue; // the same event in two accounts
                Card card = allDay ? allDay(title, begin, end, today)
                        : timed(c, title, begin, end, q.getString(5), q.getString(6), now, until, next);
                if (card == null) continue;
                Uri event = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, q.getLong(0));
                Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(event, "vnd.android.cursor.item/event")
                        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
                        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end);
                card.open = Taps.activity(c, Taps.prefer(c, i, CALENDAR), (int) begin);
                all.add(card);
                // Tomorrow's stay in the calendar list, unless they are less than an hour away.
                if (card.rank == 0 || card.day.equals("Today") && (allDay || begin <= ahead)) out.add(card);
            }
        } catch (RuntimeException e) {
            Log.w("Glance", "calendar failed", e);
        }
        all.sort(java.util.Comparator.comparing((Card k) -> k.day).thenComparing(k -> !k.time.equals("All day")));
        return out;
    }

    private static Card allDay(String title, long begin, long end, LocalDate today) {
        LocalDate first = Instant.ofEpochMilli(begin).atZone(ZoneOffset.UTC).toLocalDate();
        LocalDate after = Instant.ofEpochMilli(end).atZone(ZoneOffset.UTC).toLocalDate();
        if (!after.isAfter(today) || first.isAfter(today.plusDays(1))) return null;
        // After the day's timed events.
        Card card = new Card(R.drawable.ic_event, title, "All day", today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1);
        card.day = day(first, today);
        card.time = "All day";
        card.brief = "all day";
        card.slot = "today";
        return card;
    }

    private static Card timed(Context c, String title, long begin, long end, String place, String about, long now,
            long until, Clock next) {
        if (end <= now || begin > until) return null;
        next.at(begin);
        next.at(end);
        next.at(begin + 10 * MIN);
        if (begin > now) next.at(begin - HOUR);
        ZoneId zone = ZoneId.systemDefault();
        LocalDate day = Instant.ofEpochMilli(begin).atZone(zone).toLocalDate(), today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        String range = DateUtils.formatDateRange(c, begin, end, DateUtils.FORMAT_SHOW_TIME);
        String at = DateFormat.getTimeFormat(c).format(new Date(begin));
        String when, brief = at;
        // One that is under way gives way to whatever starts within half an hour.
        long order = begin;
        if (begin <= now) {
            when = "Now · until " + DateFormat.getTimeFormat(c).format(new Date(end));
            brief = "until " + DateFormat.getTimeFormat(c).format(new Date(end));
            if (now >= begin + 10 * MIN) order = now + 30 * MIN;
        } else if (begin - now < HOUR) {
            long left = (begin - now + MIN - 1) / MIN;
            next.at(begin - (left - 1) * MIN);
            brief = "in " + left + " min";
            when = "In " + left + " min · " + (end - begin < 24 * HOUR ? range : at);
        } else if (day.equals(today)) {
            when = end - begin < 24 * HOUR ? range : at;
        } else {
            when = day(day, today) + ", " + at;
        }
        String link = null;
        for (String s : new String[] {place, about}) {
            Matcher m = s == null ? null : CALL.matcher(s);
            if (link == null && m != null && m.find()) link = m.group();
        }
        boolean real = place != null && !place.isBlank() && !place.contains("://");
        if (real) when += " · " + place.split("[,\\n(]", 2)[0].trim();
        Card card = new Card(FLIGHT.matcher(title).find() || title.toLowerCase(Locale.ROOT).startsWith("flight")
                ? R.drawable.ic_flight : R.drawable.ic_event, title, when, order);
        card.brief = brief;
        card.day = day(day, today);
        card.time = begin <= now ? "Now" : at;
        card.slot = begin <= now ? "now" : begin - now < HOUR ? brief : at;
        card.rank = begin - now < HOUR && now < begin + 10 * MIN ? 0 : 3;
        if (link != null && begin - now < HOUR) {
            card.actIcon = R.drawable.ic_video;
            card.actLabel = R.string.join;
            card.act = Taps.activity(c, new Intent(Intent.ACTION_VIEW, Uri.parse(link)), (int) begin);
        } else if (real) {
            card.actIcon = R.drawable.ic_directions;
            card.actLabel = R.string.directions;
            Uri maps = Uri.parse("https://www.google.com/maps/dir/?api=1&destination=" + Uri.encode(place));
            card.act = Taps.activity(c, Taps.prefer(c, new Intent(Intent.ACTION_VIEW, maps), "com.google.android.apps.maps"), 0);
        }
        return card;
    }

    private static String day(LocalDate d, LocalDate today) {
        if (!d.isAfter(today)) return "Today";
        if (d.equals(today.plusDays(1))) return "Tomorrow";
        return d.format(java.time.format.DateTimeFormatter.ofPattern("EEE", Locale.getDefault()));
    }
}
