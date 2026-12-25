package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import com.google.errorprone.annotations.CheckReturnValue;
import java.util.Collection;
import java.util.List;

/**
 * READ_COMMITTED transaction admission for exact native identities; a lock is not an identity
 * match.
 */
public interface PersonDataWriteFence {
    /**
     * Hold until the content write commits; refuse identities with a permanent processing control.
     */
    @CheckReturnValue
    boolean holdForWrite(List<PersonIdentity> identities);

    @CheckReturnValue
    boolean holdForAccountWrite(long accountId);

    /** Admits an active account's own record, including when it has no linked provider. */
    @CheckReturnValue
    boolean holdForAccountRecordWrite(long accountId);

    /**
     * Admits as {@link #holdForAccountRecordWrite} does, and locks the account row for an update of the row itself. The
     * row lock comes after the identity locks, in the order that erasure takes them, so the writer never holds the row
     * while it waits for an identity.
     */
    @CheckReturnValue
    boolean holdForAccountRecordUpdate(long accountId);

    /**
     * Takes the locks of {@link #holdForWrite} and decides nothing: each write that follows admits its own person
     * again, and does not wait. An erasure holds a person's lock and then locks account rows. A writer that admits
     * several people, and locks a row with each, takes all their locks first.
     */
    void holdBeforeAdmission(List<PersonIdentity> identities);

    /** Does the same for the linked identities of the accounts. */
    void holdAccountsBeforeAdmission(Collection<Long> accountIds);

    /** Finish admitted writers before checking the preview and installing permanent controls. */
    void holdForErasure(List<PersonIdentity> identities);
}
