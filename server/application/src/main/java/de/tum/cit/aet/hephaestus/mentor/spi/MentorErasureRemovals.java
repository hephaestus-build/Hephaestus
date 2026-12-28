package de.tum.cit.aet.hephaestus.mentor.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalRemoval;
import java.util.List;
import java.util.function.Consumer;

/**
 * The person's own Slack posts that their erasure removes, and how each removal stands (#5447 C, B40). The erasure
 * waits at the {@code mentor_effect} step while one is pending.
 */
public interface MentorErasureRemovals {
    /**
     * Locks the person's mentor rows in the order of every mentor eraser (transactions.mdx § 6), before a store deletes
     * any of them. It runs in the erasure step's transaction, under the person's binding.
     */
    void lockRows(long accountId);

    /**
     * Writes phase 1 as {@link MentorEffectRetractions#retractForErasure} does. It hands {@code record} what
     * {@link #personal} reads, inside the transaction that writes the person's own retracts, before it commits.
     */
    void retractPersonal(long accountId, Consumer<List<ExternalRemoval>> record);

    /** Ids and codes only. Keyed by the original effect: it is stable while a post is in flight. */
    List<ExternalRemoval> personal(long accountId);
}
