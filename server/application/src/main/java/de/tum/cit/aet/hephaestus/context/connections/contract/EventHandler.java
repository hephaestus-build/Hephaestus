package de.tum.cit.aet.hephaestus.context.connections.contract;

/** Handles deliveries of one tool and event name. */
public interface EventHandler {
    String tool();

    String eventName();

    /**
     * Runs without a transaction, so a handler can ask the provider first. A step claim shares the transaction
     * of the writes it tracks.
     *
     * <p>What this method throws decides about the event: the inbox tries it again or keeps it for a replay. So a handler
     * does not swallow a failure.
     */
    Answer handle(Event event, EventSteps steps);

    /** An event waits while its handler is disabled. */
    default boolean isEnabled() {
        return true;
    }

    sealed interface Answer {
        record Done() implements Answer {}

        /** The inbox acknowledges the event without a mark of activity. */
        record Skipped() implements Answer {}

        /**
         * The content cannot be read, so the inbox keeps the event for a replay.
         *
         * @param failure the class of the failure for the list of failed events. A message can quote the content, so it
         *     never stands here.
         */
        record Unreadable(String failure) implements Answer {}
    }
}
