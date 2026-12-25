package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Finds, after a database restore, the accounts of the person whom a fact names. A person can link an identity after the
 * backup, which then holds that identity under an account that nobody signed in to, or under none.
 */
public interface RestoredPeople {

    /**
     * The accounts that hold one identity.
     *
     * @param accounts the account that the fact names, and each one that nobody ever signed in to
     * @param otherPerson whether another person's account holds the identity: a fact never reaches it
     */
    record Owners(List<Long> accounts, boolean otherPerson) {}

    /**
     * @param accountId the account that the fact names
     * @param addresses the identity at each stored address of its provider, the exact one first
     * @param linkedAt when the person linked the identity, or null if the fact does not say. A provider can give a user
     *     ID to somebody else later, so a link after this time is another person's
     */
    Owners ownersOf(long accountId, List<PersonIdentity> addresses, @Nullable Instant linkedAt);

    /**
     * Gives an identity without an account an unclaimed one, so that the next sync and the next sign-in find it.
     *
     * @param linkedAt when the person linked the identity, so that the sign-in of a later holder is refused, or null if
     *     no fact says it
     * @return the account, or empty for an identity that takes none
     */
    Optional<Long> newAccountFor(PersonIdentity identity, @Nullable Instant linkedAt);

    /** Whether an account other than {@code accountId} linked the identity after {@code linkedAt}. */
    boolean linkedByAnotherAfter(Instant linkedAt, List<PersonIdentity> addresses, @Nullable Long accountId);

    /** Whether nobody ever signed in to the account. */
    boolean neverClaimed(long accountId);
}
