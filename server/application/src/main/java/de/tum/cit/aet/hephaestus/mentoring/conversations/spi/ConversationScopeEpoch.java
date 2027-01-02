package de.tum.cit.aet.hephaestus.mentoring.conversations.spi;

/**
 * The scope epoch invalidates old data after a removal. The position orders reads and changes within the session.
 */
public final class ConversationScopeEpoch {

    public static final String HEADER = "X-Conversation-Scope-Epoch";
    public static final String POSITION_HEADER = "X-Conversation-Position";

    private ConversationScopeEpoch() {}
}
