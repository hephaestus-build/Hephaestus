package de.tum.cit.aet.hephaestus.connections.contract;

/** Handles deliveries of one tool and event name. */
public interface EventHandler {
    String tool();

    String eventName();

    /** Runs outside a transaction. The inbox retries or holds the event when this method fails. */
    Answer handle(Event event, EventSteps steps);

    /** An event waits while its handler is disabled. */
    default boolean isEnabled() {
        return true;
    }

    sealed interface Answer {
        record Done() implements Answer {}

        /** The class name for the failed events list. */
        record Unreadable(String failure) implements Answer {}
    }
}
