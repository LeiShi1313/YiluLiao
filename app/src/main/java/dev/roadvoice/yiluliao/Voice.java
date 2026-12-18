package dev.roadvoice.yiluliao;

import android.appwidget.AppWidgetHost;
import android.content.Context;
import android.content.SharedPreferences;

/** Shared change notifications for the car service and the phone screen. */
final class Voice {
    private Voice() {}

    static SharedPreferences prefs(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("local", Context.MODE_PRIVATE);
        // Retire pre-0.6 preferences on upgrade, even if the car connects before
        // the phone UI opens. The encrypted credential lives in a separate file.
        if (prefs.contains("route") || prefs.contains("two_modes") || prefs.contains("connected")
                || prefs.contains("bridge") || prefs.contains("sound") || prefs.contains("car")
                || prefs.contains("phone") || prefs.contains("voiceWidget") || prefs.contains("binding")) {
            if (prefs.contains("voiceWidget") || prefs.contains("binding")) {
                try { new AppWidgetHost(context, 1717).deleteHost(); }
                catch (RuntimeException ignored) { /* Already removed by the OS. */ }
            }
            prefs.edit().remove("route").remove("two_modes").remove("connected")
                    .remove("bridge").remove("sound").remove("car").remove("phone")
                    .remove("voiceWidget").remove("binding").apply();
        }
        return prefs;
    }
}
