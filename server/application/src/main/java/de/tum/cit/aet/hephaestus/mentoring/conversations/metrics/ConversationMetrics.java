package de.tum.cit.aet.hephaestus.mentoring.conversations.metrics;

public final class ConversationMetrics {

    /**
     * A conversation authority guard that a writer held, by guard, and by whether a later read found it free or it stayed
     * held.
     */
    public static final String AUTHORITY_BUSY = "conversation.authority.busy";

    /** How long a transaction held the conversation context fence of a workspace exclusively. */
    public static final String CONTEXT_FENCE_HOLD = "conversation.context.fence.hold";

    private ConversationMetrics() {}
}
