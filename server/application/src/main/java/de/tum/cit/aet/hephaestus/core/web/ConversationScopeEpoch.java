package de.tum.cit.aet.hephaestus.core.web;

/**
 * The response header in which a read of the conversation names its scope epoch. The controllers write
 * it and the CORS rules expose it, so a page on another origin can read it.
 */
public final class ConversationScopeEpoch {

    public static final String HEADER = "X-Conversation-Scope-Epoch";

    private ConversationScopeEpoch() {}
}
