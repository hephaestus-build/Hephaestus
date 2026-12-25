package de.tum.cit.aet.hephaestus.connections.inbox;

import java.time.Instant;
import org.springframework.modulith.NamedInterface;

/**
 * One attempt to handle a stored event. A step that an attempt committed stays committed, so a retry or a replay of the
 * event skips it. It belongs to the thread that handles the event.
 */
@NamedInterface(name = "spi", propagate = false)
public interface EventAttempt {

    /**
     * For work that no stored event started, such as a sync: every step that it claims runs. It has no {@link #stored
     * event} and nothing to run {@link #once}.
     */
    static EventAttempt none() {
        return new EventAttempt() {
            @Override
            public ProviderEvent stored() {
                throw new IllegalStateException("No stored event started this work");
            }

            @Override
            public void once(Runnable writes) {
                throw new IllegalStateException("Only the handling of a stored event runs once");
            }

            @Override
            public boolean claim(String step) {
                return true;
            }

            @Override
            public boolean completed(String step) {
                return false;
            }

            @Override
            public boolean isEvent() {
                return false;
            }

            @Override
            public Instant receivedAtOr(Instant fallback) {
                return fallback;
            }

            @Override
            public boolean isTooLateToRespond() {
                return false;
            }

            @Override
            public boolean isLastCounted() {
                return false;
            }
        };
    }

    /** The event as the receiver stored it. Work that no event started has none. */
    ProviderEvent stored();

    /** Runs {@code writes} in one transaction, at most once for each event. */
    void once(Runnable writes);

    /**
     * Claims a step in the same transaction as its writes. False if an earlier attempt committed it. The name of a step
     * is stored, so a new name lets a step run a second time for an event that an earlier version handled in part.
     */
    boolean claim(String step);

    /** A handler can skip a provider call when the step that needed it already committed. */
    boolean completed(String step);

    /** Whether an event started this work. */
    boolean isEvent();

    /** Retries and replays keep the original time of receipt. */
    Instant receivedAtOr(Instant fallback);

    /**
     * Whether the event waited so long, since its receipt or its last replay, that a review or an answer now would
     * surprise the person. The handler then only updates what is stored.
     */
    boolean isTooLateToRespond();

    /** Whether another counted failure would leave the event for a replay. */
    boolean isLastCounted();
}
