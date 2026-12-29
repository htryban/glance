package com.trydent.glance;

/** Collects the moments at which the picture changes; the earliest one after now is the next redraw. */
final class Clock {
    final long now;
    long next;

    Clock(long now) {
        this.now = now;
        next = now + 30 * 60_000L;
    }

    void at(long t) { if (t > now && t < next) next = t; }
}
