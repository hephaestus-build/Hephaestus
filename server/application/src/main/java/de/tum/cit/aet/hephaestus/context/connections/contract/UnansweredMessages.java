package de.tum.cit.aet.hephaestus.context.connections.contract;

/** For an answer that is given up only after the handling of the event ended. */
public interface UnansweredMessages {
    /** Stores why the person who wrote the message of this event gets no answer. An earlier reason stays. */
    void record(long workspaceId, long eventId, Unanswered reason);
}
