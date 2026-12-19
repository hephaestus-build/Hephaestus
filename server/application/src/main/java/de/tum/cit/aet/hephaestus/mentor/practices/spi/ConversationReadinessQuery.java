package de.tum.cit.aet.hephaestus.mentor.practices.spi;

/**
 * Whether an active workspace has a model that can answer a member's question under at least one AI choice.
 * An enabled In-house or Cloud conversation assignment must resolve to an available model.
 * Implementations fail closed.
 */
public interface ConversationReadinessQuery {
    boolean isReady(long workspaceId);
}
