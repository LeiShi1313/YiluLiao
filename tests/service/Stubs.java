package dev.roadvoice.yiluliao;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

// Kept out of the app source set and APK. No actual microphone or network calls.
class R {
    static class drawable {
        static final int ic_voice_status = android.R.drawable.ic_btn_speak_now;
        static final int wave = android.R.drawable.ic_btn_speak_now;
        static final int car_end = android.R.drawable.ic_delete;
    }
}
class MainActivity extends Activity {}
class Voice {
    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("test", Context.MODE_PRIVATE);
    }
}
class ApiAccess {
    static boolean configured = true;
    static boolean reject;
    static volatile int requests;
    static boolean configured(Context c) { return configured; }
    static String bearer(Context c) throws Exception {
        requests++;
        if (reject) throw new Exception("must not surface");
        return "fake";
    }
}
class RealtimeEngine {
    interface Listener {
        void ready();
        void failed(String reason);
        void activity();
        default void speaking(boolean active) {}
    }
    static Listener last;
    static boolean autoReady = true;
    static int opened, closed;
    RealtimeEngine(Context c, Listener listener) { last = listener; }
    void start(String bearer) {
        opened++;
        if (autoReady) last.ready();
    }
    void close() { closed++; }
}
