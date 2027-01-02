package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import com.google.errorprone.annotations.CheckReturnValue;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the removal of people allows: whether a person is being removed or was removed, what a removal that still runs
 * holds, and the holds that keep a removal out while something is written about a person.
 *
 * <p>An answer ({@code isRemoved}, {@code removedAccounts}, {@code held…}) takes no lock, so a removal can start right
 * after it. A write about a person asks a {@code hold…} instead: the write fence of the person. It takes a shared lock
 * for each identity of the person, and a removal that starts waits until the writer's transaction ends. Each hold
 * requires a transaction in READ COMMITTED, because an older snapshot can miss a removal that committed during the wait.
 * A lock is not an identity match.
 */
public interface Removals {
    String ABOUT_ACCOUNT = "about_account_id";

    /**
     * Whether the person of this exact provider identity is being removed or was removed. The answer stays, so ask again
     * after a mirror is recreated.
     */
    boolean isRemoved(long serverId, String subject, @Nullable String teamId);

    /** The accounts among {@code accountIds} that are being removed or were removed, or of which an identity was. */
    Set<Long> removedAccounts(Collection<Long> accountIds);

    /**
     * The rows among {@code ids} that a removal holds, from its admission until it completes, also while it stopped
     * and waits to resume. The answer is the newest one, also when the caller's transaction reads an older snapshot.
     */
    Set<UUID> held(Held kind, Collection<UUID> ids);

    /**
     * As {@link #held}, read in the caller's transaction. A fresh transaction can see a removal that
     * finished after the caller's snapshot: it holds nothing any more, and the snapshot still has what it deleted.
     * Requires a transaction. A caller that read content before this call needs REPEATABLE READ, or a fence that lets
     * no removal go on in between.
     */
    Set<UUID> heldInSnapshot(Held kind, Collection<UUID> ids);

    /**
     * Every row that an active removal holds, by store, read in the caller's transaction as {@link #heldInSnapshot}
     * reads it. Compare a selected row through {@link #rowItself}.
     */
    Map<String, Set<PersonDataSelection.RowKey>> heldRows();

    /**
     * The key without the account that a check is about. The selection of a check names that account too, and the
     * account can change while the removal is open.
     */
    static PersonDataSelection.RowKey rowItself(PersonDataSelection.RowKey row) {
        if (!row.columns().containsKey(ABOUT_ACCOUNT)) return row;
        var key = new HashMap<>(row.columns());
        key.remove(ABOUT_ACCOUNT);
        return new PersonDataSelection.RowKey(key);
    }

    /** Holds until the content write commits. False, also with the locks held, when one of the people is removed. */
    @CheckReturnValue
    boolean holdForWrite(List<PersonIdentity> identities);

    /**
     * Holds the linked identities of the account and then its row until the write commits, in the order that a removal
     * takes them. The writer thus never holds the row while it waits for an identity. False, also with locks held, when
     * the account or one of its identities is removed, or when the account is not one that {@code kind} admits.
     */
    @CheckReturnValue
    boolean holdForAccount(long accountId, AccountWrite kind);

    /**
     * Takes the locks of {@link #holdForWrite} and decides nothing: each write that follows admits its own person
     * again, and does not wait. A removal holds a person's lock and then locks account rows. A writer that admits
     * several people, and locks a row with each, takes all their locks first.
     */
    void holdBeforeAdmission(List<PersonIdentity> identities);

    /** Does the same for the linked identities of the accounts. */
    void holdAccountsBeforeAdmission(Collection<Long> accountIds);

    /** What a writer writes about an account: whom it may be about, and how the account row is locked. */
    enum AccountWrite {
        /** Content about the person of an active or unclaimed account with a linked identity. It shares the row. */
        CONTENT,
        /** A record of an active account's own, also without a linked identity. It shares the row. */
        RECORD,
        /**
         * An update of the row of an active account, or another write that must run alone for that account, also without
         * a linked identity. No other account write shares the row with it. Two writers that take {@link #RECORD} first
         * and update the row later can deadlock.
         */
        RECORD_UPDATE
    }

    /** What a removal can hold. */
    enum Held {
        /**
         * A result that the removal deletes, or whose text it clears (#5223). The removal deletes it in a later step
         * than the review items that name whose words it copied, so a read in between cannot check those people.
         */
        CHECK,
        /**
         * A practice trial whose report the removal clears, also one that only quotes the person, after the source of
         * that quote is gone.
         */
        TRIAL
    }
}
