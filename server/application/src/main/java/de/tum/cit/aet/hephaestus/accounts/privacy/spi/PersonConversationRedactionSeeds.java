package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/**
 * A person-data store whose erasure redacts conversation entries. It names, from its frozen selection, the entries of one
 * owner's conversations that its step will hand to the redaction, so the account export can leave them out while the
 * erasure is active (#5668). Its {@code erase} reads the same entries without the owner filter.
 */
public interface PersonConversationRedactionSeeds {
    ConversationRedactionSeed pendingConversationRedaction(
            PersonDataSelection selection, PersonScope frozenScope, long ownerAccountId);
}
