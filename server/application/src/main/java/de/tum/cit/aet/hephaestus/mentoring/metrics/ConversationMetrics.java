package de.tum.cit.aet.hephaestus.mentoring.metrics;

public final class ConversationMetrics {

    /**
     * A conversation authority guard that a writer held, by guard, and by whether a later read found it free or it stayed
     * held.
     */
    public static final String AUTHORITY_BUSY = "conversation.authority.busy";

    /** Deletes of Hephaestus's own Slack replies for an erasure, by {@code outcome} and {@code code}. */
    public static final String ERASED_REPLY_DELETES = "person.data.slack.reply.deletes";

    /** How long a transaction held the conversation context fence of a workspace exclusively. */
    public static final String CONTEXT_FENCE_HOLD = "conversation.context.fence.hold";

    private ConversationMetrics() {}
}
