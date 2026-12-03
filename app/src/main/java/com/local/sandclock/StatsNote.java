package com.local.sandclock;

import java.util.Calendar;

/**
 * When a scene's fun-stats line is due: about 20 s after the scene appears, then every quarter
 * of an hour (at `offset` minutes past each quarter), each time a different line. Shared by every
 * scene, so the lines don't get missed when scenes rotate.
 */
final class StatsNote {
    static final int EVERY_MIN = 15;
    private static final long START_MS = 20_000;

    private final int offset;
    private long firstAt = -1;
    private int lastSlot = -1;
    private boolean startShown;

    StatsNote(int offset) { this.offset = offset % EVERY_MIN; }

    /** A pick for the stats message (0 or more) when a line is due now, else -1. Ask only when one could show. */
    int due(Calendar c) {
        long now = c.getTimeInMillis();
        if (firstAt < 0) firstAt = now;
        int m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE), slot = m / EVERY_MIN;
        if (!startShown && now - firstAt >= START_MS) {
            startShown = true;
            lastSlot = slot;
            return slot + 7;
        }
        if (m % EVERY_MIN == offset && c.get(Calendar.SECOND) < 30 && slot != lastSlot) {
            lastSlot = slot;
            return slot;
        }
        return -1;
    }
}
