package com.trydent.glance;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** The scheduled redraws, clock and alarm changes, restarts, and "dismiss" on a card. */
public class Events extends BroadcastReceiver {
    static final String TICK = "com.trydent.glance.TICK";
    static final String DISMISS = "com.trydent.glance.DISMISS";

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (DISMISS.equals(a) && i.getData() != null) {
            String key = android.net.Uri.decode(i.getData().getEncodedSchemeSpecificPart());
            Notices.edit(c, o -> !o.optString("key").equals(key), null);
        }
        if (Intent.ACTION_BOOT_COMPLETED.equals(a) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) Jobs.schedule(c);
        Updater.refresh(c, goAsync());
    }
}
