package com.trydent.glance;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.os.Bundle;

public class GlanceWidget extends AppWidgetProvider {
    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        Jobs.schedule(c);
        Updater.refresh(c, goAsync());
    }

    @Override
    public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle o) { Updater.refresh(c, goAsync()); }

    @Override
    public void onDisabled(Context c) {
        Jobs.cancel(c);
        Updater.cancel(c);
    }
}
