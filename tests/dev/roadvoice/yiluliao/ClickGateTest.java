package dev.roadvoice.yiluliao;

import static dev.roadvoice.yiluliao.ClickGate.Action.*;

public final class ClickGateTest {
    private static int calls;

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("case " + (calls + 1));
        calls++;
    }

    public static void main(String[] args) {
        String start = ClickGate.API_START, stop = ClickGate.API_STOP;
        ClickGate gate = new ClickGate();

        // Neither old commands nor status metadata should start or end a conversation.
        for (String stale : new String[]{null, "", "live/voice", "VOICE_TAP", "check/sound",
                "state/api", "state/assistant", "car", "audio", "no_resume", "play", "other"}) {
            check(gate.take(stale, true, true, false, 0) == IGNORE);
            check(gate.take(stale, true, true, true, 0) == IGNORE);
        }

        check(gate.take(start, false, true, false, 0) == IGNORE);
        check(gate.take(stop, false, true, true, 0) == IGNORE);
        check(gate.take(start, true, false, false, 0) == IGNORE);
        check(gate.take(stop, true, true, false, 0) == IGNORE);

        // A failed start must also suppress a second tap.
        check(gate.take(start, true, true, false, 0) == START);
        check(gate.take(start, true, true, false, 1399) == IGNORE);
        check(gate.take(start, true, true, false, 1400) == START);
        check(gate.take(start, true, true, true, 1401) == IGNORE);
        check(gate.take(stop, true, true, true, 1402) == STOP);
        check(gate.take(stop, true, true, false, 1403) == IGNORE);
        check(gate.take(start, true, true, false, 2801) == IGNORE);
        check(gate.take(start, true, true, false, 2802) == START);

        // Never reopen a running call. Stop still works across browser disconnects.
        check(gate.take(start, true, true, true, 12000) == IGNORE);
        check(gate.take(stop, true, false, true, 12001) == STOP);
        check(gate.take(start, true, true, false, 12002) == IGNORE);
        check(gate.take(start, true, false, false, 15000) == IGNORE);
        check(gate.take(start, true, true, false, 15001) == START);
        System.out.println("ClickGate passed (" + calls + " checks)");
    }
}
