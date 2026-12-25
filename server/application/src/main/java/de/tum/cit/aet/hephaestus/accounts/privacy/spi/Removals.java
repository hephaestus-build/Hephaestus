package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import com.google.errorprone.annotations.CheckReturnValue;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the removal of people allows: whether a person is being removed or was removed, what a removal that still runs
 * holds, and the holds that keep a removal out while something is written about a person.
 *
 * <p>An answer ({@code is…}, {@code removedAccounts}, {@code held…}) takes no lock, so a removal can start right after
 * it. A write about a person asks a {@code hold…} instead: the write fence of the person. It takes a shared lock for
 * each identity of the person, and a removal that starts waits until the writer's transaction ends. Each hold requires
 * a transaction in READ COMMITTED, because an older snapshot can miss a removal that committed during the wait. A lock
 * is not an identity match.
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

    /** Holds until the content write commits. False, also with the locks held, when one of the people is removed. */
    @CheckReturnValue
    boolean holdForWrite(List<PersonIdentity> identities);

    /**
     * Admits a content write about the person of an active or unclaimed account that has a linked identity, and shares
     * the account row. The row lock comes after the identity locks, in the order that a removal takes them.
     */
    @CheckReturnValue
    boolean holdForAccountWrite(long accountId);

    /** Admits an active account's own record, including when it has no linked provider, and shares the account row. */
    @CheckReturnValue
    boolean holdForAccountRecordWrite(long accountId);

    /**
     * Admits as {@link #holdForAccountRecordWrite} does, and locks the account row for an update of the row itself. The
     * row lock comes after the identity locks, in the order that a removal takes them, so the writer never holds the
     * row while it waits for an identity.
     */
    @CheckReturnValue
    boolean holdForAccountRecordUpdate(long accountId);

    /**
     * Takes the locks of {@link #holdForWrite} and decides nothing: each write that follows admits its own person
     * again, and does not wait. A removal holds a person's lock and then locks account rows. A writer that admits
     * several people, and locks a row with each, takes all their locks first.
     */
    void holdBeforeAdmission(List<PersonIdentity> identities);

    /** Does the same for the linked identities of the accounts. */
    void holdAccountsBeforeAdmission(Collection<Long> accountIds);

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
