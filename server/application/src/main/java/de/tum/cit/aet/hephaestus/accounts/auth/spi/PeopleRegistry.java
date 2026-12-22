package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

public interface PeopleRegistry {
    /**
     * Holds the identities' person-data fences and ownership keys until the caller's transaction ends, and decides
     * nothing: a later {@link #ensureHuman} of one of them still decides its admission, and does not wait for a key. An
     * erasure holds a person's key and then locks account rows. So a caller that writes several people holds all their
     * keys first, before any workspace or account row.
     */
    void holdBeforeEnsuring(Collection<PersonIdentity> identities);

    /**
     * Locks the account rows of the identities' owners in id order until the caller's transaction ends, after
     * {@link #holdBeforeEnsuring} and after the caller's workspace row, as a team join, a submission, a withdrawal and
     * a team mentor run take them. It answers which of them an erasure is deleting, and leaves their rows unlocked: the
     * erasure's steps hold them.
     */
    HeldAccounts holdAccounts(Collection<PersonIdentity> identities);

    /** The account rows that {@link #holdAccounts} holds, and the accounts that an erasure is deleting. */
    record HeldAccounts(Set<Long> held, Set<Long> erasing) {}

    /**
     * Share-locks the account row until the caller's transaction ends, without waiting. True when it got the row and no
     * erasure is deleting the account. A caller that already holds a workspace takes no other account row any other
     * way, because each erasure step holds account rows while it waits for workspaces.
     */
    boolean tryHoldUnerased(long accountId);

    /** The identity's account, created unclaimed if it has none, or the reason it takes none now. */
    HumanAccount ensureHuman(PersonIdentity identity, String displayName);

    /**
     * The account that owns the identity now, without creating one or waiting for a lock. A disabled identity answers
     * its owner too, so a provider departure ends the grant of a person who disconnected the link.
     */
    Optional<Long> findHuman(PersonIdentity identity);

    /**
     * The subjects of every link without a team that the identity's owner holds at the identity's provider,
     * disconnected ones and the identity itself included. An identity without an owner has none.
     */
    List<String> linkedSubjects(PersonIdentity identity);

    /**
     * Gives the identity's account to the person whom the provider just authenticated. {@code providerAccountCreatedAt}
     * is the creation date that the provider states for them, or null if it states none. An unclaimed account whose
     * identity Hephaestus filed before that date belongs to somebody else, so the claim is refused.
     */
    long claim(PersonIdentity identity, @Nullable Instant providerAccountCreatedAt);
}
