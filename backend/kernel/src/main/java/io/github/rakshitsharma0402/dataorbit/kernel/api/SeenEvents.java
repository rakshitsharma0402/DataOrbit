package io.github.rakshitsharma0402.dataorbit.kernel.api;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A bounded memory of recently handled event IDs, for in-memory listeners that must ignore a
 * repeated delivery (listeners with tables use a unique constraint on the event ID instead).
 */
public final class SeenEvents {

    private final Map<EventId, Boolean> seen;

    public SeenEvents(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.seen = new LinkedHashMap<>(16, 0.75f, false) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<EventId, Boolean> eldest) {
                return size() > capacity;
            }
        };
    }

    /** Records the ID; returns false if it was already recorded (a duplicate delivery). */
    public synchronized boolean firstTime(EventId eventId) {
        return seen.putIfAbsent(eventId, Boolean.TRUE) == null;
    }
}
