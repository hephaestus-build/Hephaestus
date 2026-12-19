package de.tum.cit.aet.hephaestus.accounts.core.auth.spi;

import java.util.Collection;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Resolves account ids to the name and contact an instance administrator sees next to a record the
 * account produced. A module that stores {@code account_id} columns (product feedback)
 * batches one lookup per page instead of importing the {@code Account} entity.
 */
public interface AccountSummaryQuery {
    /**
     * Keyed by id. An unknown id is absent, and so is every account that an erasure suppresses: running, failed or
     * done, or with an erased identity. No reader may name such an account.
     */
    Map<Long, AccountSummary> findAllByIds(Collection<Long> accountIds);

    /**
     * The names that a redaction removes from text, so it also returns an account whose erasure runs or failed. Only
     * the tombstone of an erased account is absent. Never show these summaries.
     */
    Map<Long, AccountSummary> findAllToRedact(Collection<Long> accountIds);

    record AccountSummary(
            long id, String displayName, @Nullable String email) {}
}
