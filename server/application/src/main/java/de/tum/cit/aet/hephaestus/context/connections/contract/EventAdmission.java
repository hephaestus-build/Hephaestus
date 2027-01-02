package de.tum.cit.aet.hephaestus.context.connections.contract;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/** Decides what to store in the transaction that receives a verified delivery. */
public interface EventAdmission {
    String tool();

    /** The one event handled directly, or null for events of the tool that have a queue handler. */
    @Nullable
    String onlyEvent();

    /** How long each statement can wait for a lock. */
    Duration lockWait();

    /** Runs with the connection held and the empty inbox row stored. An exception rolls back the receipt and its writes. */
    Answer receive(Event event);

    sealed interface Answer {
        /** Drops the inbox row. */
        record StoreNothing() implements Answer {}

        /** Keeps the handled row with its empty payload. */
        record Consumed() implements Answer {}

        /** Queues the event with the supplied JSON text, or the received content if null. */
        record Later(@Nullable String reduced) implements Answer {
            @Override
            public String toString() {
                return "Later[reduced=" + (reduced != null) + "]";
            }
        }
    }
}
