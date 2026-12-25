package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the removal of people allows to read: whether a person is being removed or was removed, and what a removal that
 * still runs holds.
 * An answer takes no lock. A write about a person asks {@link PersonDataWriteFence}.
 */
public interface Removals {
    /**
     * Whether the person of this exact provider identity is being removed or was removed. The answer stays, so ask again
     * after a mirror is recreated.
     */
    boolean isRemoved(long providerId, String subject, @Nullable String teamId);

    /** Whether the account is being removed or was removed, or one of its identities was. */
    boolean isAccountRemoved(long accountId);

    /** {@link #isAccountRemoved} of many accounts in one read: the accounts among them that it answers yes for. */
    Set<Long> removedAccounts(Collection<Long> accountIds);

    /**
     * The rows among {@code ids} that a removal holds, from its admission until it completes, also while it stopped
     * and waits to resume. The answer is the newest one: it does not come from the caller's transaction.
     */
    Set<UUID> held(Held kind, Collection<UUID> ids);

    /** {@link #held(Held, Collection)} of one row. */
    boolean isHeld(Held kind, UUID id);

    /**
     * As {@link #held(Held, Collection)}, read in the caller's transaction. A fresh transaction can see a removal that
     * finished after the caller's snapshot: it holds nothing any more, and the snapshot still has what it deleted.
     * Requires a transaction. A caller that read content before this call needs REPEATABLE READ, or a fence that lets
     * no removal go on in between.
     */
    Set<UUID> heldInSnapshot(Held kind, Collection<UUID> ids);

    /** What a removal can hold. */
    enum Held {
        /** A review job, also one that only its evidence copy names. */
        REVIEW_JOB,
        /**
         * A result that the removal deletes, or whose text it clears (#5223). The removal deletes it in a later step
         * than the review items that name whose words it copied, so a read in between cannot check those people.
         */
        RESULT,
        /**
         * Feedback that the removal deletes (#5622). The removal deletes its basis first, so a read through the basis
         * to {@link #RESULT} cannot find it between those steps.
         */
        FEEDBACK,
        /**
         * A practice trial whose report the removal clears, also one that only quotes the person, after the source of
         * that quote is gone.
         */
        TRIAL
    }
}
