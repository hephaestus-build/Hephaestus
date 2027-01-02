package de.tum.cit.aet.hephaestus.mentoring.conversations.spi;

/**
 * Whether this server has a runtime and an active workspace has a model that can answer a member's question under at least one AI choice.
 * An enabled In-house or Cloud conversation assignment must resolve to an available model.
 * Implementations fail closed.
 */
public interface ConversationReadinessQuery {
    boolean isReady(long workspaceId);

    /**
     * Whether Hephaestus can answer this person in the workspace now: {@link #isReady}, with a model within their own AI
     * choice. Without a choice, nothing answers them.
     */
    boolean answers(long workspaceId, long accountId);
}
