package com.trydent.glance;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Optional: picks deliveries, rides, boarding passes and flight changes out of notifications, since Google keeps its own
 * list of these to itself. Only matching lines from the apps below are kept, on the phone, until they expire.
 */
public class Notices extends NotificationListenerService {
    private static final Set<String> MAIL = Set.of("com.google.android.gm", "com.yahoo.mobile.client.android.mail",
            "com.microsoft.office.outlook");
    private static final Set<String> SHIPPING = Set.of("com.amazon.mShop.android.shopping", "com.shopify.arrive",
            "com.ups.mobile.android", "com.fedex.ida.android", "com.usps.mobile.android");
    private static final Set<String> TRAVEL = Set.of("com.google.android.apps.walletnfcrel", "com.aa.android",
            "com.united.mobile.android", "com.southwestairlines.mobile", "com.delta.mobile.android", "com.jetblue.JetBlueAndroid");
    /** Shown for as long as their notification is up. */
    private static final Set<String> LIVE = Set.of("com.dd.doordash", "com.ubercab", "com.ubercab.eats", "me.lyft.android");

    private static final int I = Pattern.CASE_INSENSITIVE;
    static final Pattern TODAY = Pattern.compile("\\bout for delivery\\b|\\barriving (today|soon|by|between)\\b|\\bstops? away\\b"
            + "|\\b(package|order|shipment|delivery)\\b.{0,40}\\b(arrives?|arriving|delivered|due|scheduled)\\b.{0,20}\\btoday\\b", I);
    static final Pattern DONE = Pattern.compile("^\\W*delivered\\b|\\b(was|has been|been|were) delivered\\b"
            + "|\\b(package|order|shipment)\\b.{0,30}(?<!be )\\bdelivered\\b(?!.{0,12}\\b(today|tomorrow|by|soon)\\b)", I);
    static final Pattern TRIP = Pattern.compile("\\bboarding\\b|\\bgate\\b|\\bflight\\b|\\bcheck[- ]?in\\b", I);
    static final Pattern MAIL_TRIP = Pattern.compile("\\b(time to|ready to|you can now) check[- ]?in\\b|\\bcheck[- ]?in (is )?(now )?(open|available)\\b"
            + "|\\bgate (change|changed)\\b|\\bflight\\b.{0,40}\\b(delayed|cancell?ed|changed)\\b", I);
    static final Pattern RIDE = Pattern.compile("\\barriv|\\bon the way\\b|\\bheading\\b|\\bpick(ing|ed)? ?up\\b|\\bmins?\\b|\\bminutes?\\b|\\bdriver\\b|\\bdasher\\b|\\bpreparing\\b", I);

    /** The notifications' own tap targets, while this process lives; after that a tap opens the app. */
    private static final Map<String, PendingIntent> TARGETS = new ConcurrentHashMap<>();

    @Override
    public void onListenerConnected() {
        try {
            Set<String> up = new java.util.HashSet<>();
            for (StatusBarNotification n : getActiveNotifications()) {
                up.add(n.getKey());
                take(n);
            }
            edit(this, o -> !o.optBoolean("live") || up.contains(o.optString("key")), null);
        } catch (RuntimeException e) {
            Log.w("Glance", "notifications not readable", e);
        }
        Updater.refresh(this);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification n) {
        if (take(n)) Updater.refresh(this);
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification n) {
        if (LIVE.contains(n.getPackageName()) && edit(this, o -> !o.optString("key").equals(n.getKey()), null)) Updater.refresh(this);
    }

    private boolean take(StatusBarNotification n) {
        String pkg = n.getPackageName();
        boolean mail = MAIL.contains(pkg), ship = SHIPPING.contains(pkg), trip = TRAVEL.contains(pkg), live = LIVE.contains(pkg);
        if (!mail && !ship && !trip && !live) return false;
        Notification note = n.getNotification();
        if ((note.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return false;
        Bundle x = note.extras;
        String title = text(x, Notification.EXTRA_TITLE), body = text(x, Notification.EXTRA_TEXT);
        long now = System.currentTimeMillis();
        long midnight = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        // Mail: the sender is the title and the subject comes first in the text.
        JSONObject o = match(mail, ship, trip, live, title, body);
        if (o == null || n.getPostTime() < now - 12 * 3_600_000L) return false;
        try {
            String kind = o.getString("kind");
            long until = kind.equals("done") ? n.getPostTime() + 2 * 3_600_000L
                    : kind.equals("today") ? midnight : n.getPostTime() + 6 * 3_600_000L;
            if (until <= now) return false;
            o.put("key", n.getKey()).put("pkg", pkg).put("until", until).put("at", n.getPostTime()).put("live", live);
        } catch (JSONException e) {
            return false;
        }
        if (note.contentIntent != null) TARGETS.put(n.getKey(), note.contentIntent);
        boolean done = o.optString("kind").equals("done");
        return edit(this, old -> !old.optString("key").equals(n.getKey())
                && !(done && old.optString("kind").equals("today") && old.optString("pkg").equals(pkg)), o);
    }

    /** What a notification says, or null when it is none of ours. */
    static JSONObject match(boolean mail, boolean ship, boolean trip, boolean live, String title, String body) {
        String subject = body.split("\\n", 2)[0].trim();
        String all = mail ? subject : title + " " + body;
        String kind, head, line;
        if ((ship || mail) && DONE.matcher(all).find()) {
            kind = "done";
            head = "Package delivered";
            line = mail ? title + " · " + subject : first(body, title);
        } else if ((ship || mail) && TODAY.matcher(all).find()) {
            kind = "today";
            head = "Package arriving today";
            line = mail ? title + " · " + subject : first(body, title);
        } else if (trip && TRIP.matcher(all).find() || mail && MAIL_TRIP.matcher(all).find()) {
            kind = "trip";
            head = mail ? subject : first(title, body);
            line = mail ? title : first(body, "");
        } else if (live && RIDE.matcher(all).find()) {
            kind = "ride";
            head = first(title, body);
            line = first(body, "");
        } else {
            return null;
        }
        try {
            return new JSONObject().put("kind", kind).put("title", head).put("sub", line);
        } catch (JSONException e) {
            return null;
        }
    }

    private static String first(String a, String b) { return (a.isBlank() ? b : a).split("\\n", 2)[0].trim(); }

    private static String text(Bundle x, String key) {
        CharSequence s = x.getCharSequence(key);
        return s == null ? "" : s.toString();
    }

    interface Keep { boolean test(JSONObject o); }

    /** Rewrites the stored list; true when it changed. */
    static synchronized boolean edit(Context c, Keep keep, JSONObject add) {
        Prefs p = new Prefs(c);
        String old = p.p.getString("notices", "[]");
        long now = System.currentTimeMillis();
        JSONArray out = new JSONArray();
        try {
            if (add != null) out.put(add);
            JSONArray a = new JSONArray(old);
            for (int i = 0; i < a.length() && out.length() < 8; i++) {
                JSONObject o = a.getJSONObject(i);
                if (o.getLong("until") > now && keep.test(o)) out.put(o);
            }
        } catch (JSONException e) {
            out = new JSONArray();
        }
        if (out.toString().equals(old)) return false;
        p.put("notices", out.toString());
        return true;
    }

    static List<Card> cards(Context c, Prefs p, long now, Clock next) {
        List<Card> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p.p.getString("notices", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                if (o.getLong("until") <= now) continue;
                next.at(o.getLong("until"));
                String kind = o.getString("kind"), key = o.getString("key");
                // Rides and trips go in front of anything more than half an hour away, packages after today's next event.
                long order = kind.equals("ride") ? now : kind.equals("trip") ? now + 30 * 60_000L : now + 3 * 3_600_000L;
                Card card = new Card(kind.equals("trip") ? R.drawable.ic_flight : R.drawable.ic_package,
                        o.getString("title"), o.getString("sub"), order);
                PendingIntent t = TARGETS.get(key);
                card.open = t != null ? t : Taps.app(c, o.getString("pkg"));
                boolean live = kind.equals("ride") || kind.equals("trip");
                card.rank = live ? 0 : kind.equals("today") ? 1 : 3;
                card.slot = live ? "now" : kind.equals("today") ? "today" : "here";
                card.dismiss = true;
                card.actIcon = R.drawable.ic_close;
                card.actLabel = R.string.dismiss;
                card.act = Taps.broadcast(c, Events.DISMISS, key);
                out.add(card);
            }
        } catch (JSONException e) {
            Log.w("Glance", "bad stored notices", e);
        }
        return out;
    }
}
