package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * The entries of an account's conversations that a remaining step of an active person erasure will redact, for the
 * self-service export reads that repeat their words: the account's messages, and the posted pieces of its feedback that
 * read their words from an answer (#5668). It joins the caller's transaction.
 */
public interface PendingAnswerRedactions {
    Set<UUID> pendingAmong(long accountId, Collection<UUID> entryIds);
}
