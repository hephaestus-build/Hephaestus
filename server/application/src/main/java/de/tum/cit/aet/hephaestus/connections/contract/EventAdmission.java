package de.tum.cit.aet.hephaestus.connections.contract;

import java.time.Duration;
import java.util.Optional;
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
    Answer receive(Event event, Receipt receipt);

    /** Data for the admission of a workspace delivery. */
    interface Receipt {
        long connectionId();

        long rowId();

        /** The verified author of the first handled message of this producer for this resource. */
        Optional<String> earlierAuthor(String producer, String resource);
    }

    sealed interface Answer {
        /** Drops the inbox row. */
        record StoreNothing() implements Answer {}

        /** Keeps the row as handled, with its content only if requested. */
        record Handled(
                @Nullable String producer,
                @Nullable String resource,
                @Nullable String author,
                boolean keepsContent) implements Answer {}

        /** Queues the event with the supplied JSON text, or the received content if null. */
        record Later(@Nullable String reduced) implements Answer {
            @Override
            public String toString() {
                return "Later[reduced=" + (reduced != null) + "]";
            }
        }
    }
}
