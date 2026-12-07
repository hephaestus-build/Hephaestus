package de.tum.cit.aet.hephaestus.conversation.spi;

/**
 * A deletion from a person's own conversation raised its generation, published in the deleting transaction. Each open
 * view of that conversation reads it again.
 */
public record PersonalConversationScopeChange(long accountId) {}
