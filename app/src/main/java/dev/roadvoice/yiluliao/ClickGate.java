package dev.roadvoice.yiluliao;

/** Treat cached rows as explicit commands, never as toggles. */
final class ClickGate {
    static final String HOST = "com.google.android.projection.gearhead";
    static final String API_START = "api/start";
    static final String API_STOP = "api/stop";
    private static final long DEBOUNCE_MS = 1400;
    enum Action { START, STOP, IGNORE }

    private long nextStart;

    Action take(String id, boolean fromAuto, boolean connected, boolean running, long now) {
        if (!fromAuto) return Action.IGNORE;
        // Accept cancellation even if the browser is reconnecting.
        if (API_STOP.equals(id)) {
            if (!running) return Action.IGNORE;
            nextStart = now + DEBOUNCE_MS;
            return Action.STOP;
        }
        if (!API_START.equals(id) || !connected || running || now < nextStart) return Action.IGNORE;
        nextStart = now + DEBOUNCE_MS;
        return Action.START;
    }
}
