package de.tum.cit.aet.hephaestus.mentoring.conversation.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationRedactionSeed;

/**
 * What the remaining steps of the active person erasures will redact in one account's conversations: every request in
 * {@code ERASING} or {@code FAILED}, every step that a pass still runs (#5668). It joins the caller's transaction.
 */
public interface ActiveErasureConversationSeeds {
    ConversationRedactionSeed pendingConversationRedaction(long ownerAccountId);
}
