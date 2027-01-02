package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging;

import java.time.Clock;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Virtual time for a throttle budget: a wait returns at once, moves the time by its length and is recorded. Like
 * {@link Thread#sleep}, a wait of an interrupted thread throws and clears the flag.
 */
public final class VirtualSlackTime implements SlackTime {

    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    private final AtomicLong nanos = new AtomicLong();
    private final List<Long> waits = new CopyOnWriteArrayList<>();

    @Override
    public long nanoTime() {
        return nanos.get();
    }

    @Override
    public Instant now() {
        return START.plusNanos(nanos.get());
    }

    /** The same time for the calls that wait for a limit. */
    public Clock clock() {
        InstantSource source = this::now;
        return source.withZone(ZoneOffset.UTC);
    }

    @Override
    public void sleep(long millis) throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException();
        }
        waits.add(millis);
        advance(millis);
    }

    /** Moves the time by {@code millis}, as a call that took that long would. */
    void advance(long millis) {
        nanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(millis));
    }

    /** The waits taken so far, in ms. */
    List<Long> waits() {
        return List.copyOf(waits);
    }
}
