package de.tum.cit.aet.hephaestus.connections.contract;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Tracks writes on the thread that handles an event. Retries skip committed steps. */
public interface EventSteps {
    /** Claims the handler's default step in the same transaction as its writes. */
    boolean claimEvent();

    /** Claims a stable step name in the transaction of its writes. */
    boolean claim(String step);

    /** Checks whether a step committed, for example before a provider call. */
    boolean completed(String step);

    /** The original receipt time, if an event started this work. */
    @Nullable
    Instant eventReceipt();

    /** Whether the event waited too long for a review or an answer. */
    boolean isTooLateToRespond();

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
            public boolean isLastCounted() {
                return false;
            }
        };
    }
}
