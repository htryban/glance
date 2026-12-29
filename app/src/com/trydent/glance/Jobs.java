package com.trydent.glance;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.provider.CalendarContract;

/** The forecast every half hour, and a redraw as soon as a calendar changes. */
public class Jobs extends JobService {
    private static final int WEATHER = 1, WEATHER_NOW = 2, CALENDAR = 3;

    static void schedule(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        ComponentName me = new ComponentName(c, Jobs.class);
        if (js.getPendingJob(WEATHER) == null) {
            js.schedule(new JobInfo.Builder(WEATHER, me).setPeriodic(30 * 60_000L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build());
        }
        if (js.getPendingJob(CALENDAR) == null) watch(c);
        if (System.currentTimeMillis() - Weather.fetchedAt(new Prefs(c)) > 45 * 60_000L) weatherNow(c);
    }

    static void weatherNow(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js.getPendingJob(WEATHER_NOW) != null) return;
        js.schedule(new JobInfo.Builder(WEATHER_NOW, new ComponentName(c, Jobs.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setExpedited(true).build());
    }

    private static void watch(Context c) {
        c.getSystemService(JobScheduler.class).schedule(new JobInfo.Builder(CALENDAR, new ComponentName(c, Jobs.class))
                .addTriggerContentUri(new JobInfo.TriggerContentUri(CalendarContract.CONTENT_URI,
                        JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                .setTriggerContentUpdateDelay(2000).setTriggerContentMaxDelay(15000).build());
    }

    static void cancel(Context c) { c.getSystemService(JobScheduler.class).cancelAll(); }

    @Override
    public boolean onStartJob(JobParameters j) {
        new Thread(() -> {
            if (j.getJobId() != CALENDAR) Weather.fetch(this, new Prefs(this));
            Updater.draw(this);
            jobFinished(j, false);
            if (j.getJobId() == CALENDAR) watch(this); // a content job fires once
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters j) { return j.getJobId() == CALENDAR; }
}
