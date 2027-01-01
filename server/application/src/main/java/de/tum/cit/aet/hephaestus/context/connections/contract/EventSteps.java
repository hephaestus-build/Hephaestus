package de.tum.cit.aet.hephaestus.context.connections.contract;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Tracks writes on the thread that handles an event. Retries skip committed steps. */
public interface EventSteps {
    /** The verified inbox gives each stored delivery a stable ID. A sync has none. */
    default long eventId() {
        throw new IllegalStateException("Only a stored event has an ID");
    }

    /** As {@link #claim}, for a handler that writes only once. Connections names the step. */
    boolean claimEvent();

    /**
     * Claims a step in the same transaction as its writes. False if an earlier attempt committed it. The name of a step
     * is stored, so a new name lets a step run a second time for an event that an earlier version handled in part.
     */
    boolean claim(String step);

    /** Checks whether a step committed, for example before a provider call. */
    boolean completed(String step);

    /** The original receipt time, if an event started this work. */
    @Nullable
    Instant eventReceipt();

    /**
     * Whether the event waited so long, since its receipt or its last replay, that a review or an answer now would
     * surprise the person. The handler then only updates what is stored.
     */
    boolean isTooLateToRespond();

    /** Says why the person who wrote the message of this event gets no answer. It is stored when the handling ends. */
    void unanswered(Unanswered reason);

    /** Whether another counted failure would hold the event for replay. */
    boolean isLastCounted();

    /** Runs shared writers without tracking their steps, for example during a sync. */
    static EventSteps untracked() {
        return new EventSteps() {
            @Override
            public boolean claimEvent() {
                throw new IllegalStateException("Only a stored event has a handler step");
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
            public @Nullable Instant eventReceipt() {
                return null;
            }

            @Override
            public boolean isTooLateToRespond() {
                return false;
            }

            @Override
            public void unanswered(Unanswered reason) {}

            @Override
            public boolean isLastCounted() {
                return false;
            }
        };
    }
}
