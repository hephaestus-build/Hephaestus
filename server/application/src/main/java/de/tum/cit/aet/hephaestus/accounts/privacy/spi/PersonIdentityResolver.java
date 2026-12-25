package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public interface PersonIdentityResolver {
    /** The most provider identities that one {@link #resolve} call accepts. */
    int MAX_SUPPLIED_IDENTITIES = 32;

    record Provider(long id, String type, String serverUrl) {}

    List<Provider> providers();

    /** The providers of the identities of {@code person}. */
    List<Provider> providersOf(PersonScope person);

    /** Exact linked ownership, including retained disabled links; conflicting owners are refused. */
    Optional<Long> accountFor(PersonIdentity identity);

    PersonScope resolve(@Nullable Long accountId, List<PersonIdentity> identities);

    /**
     * The scope of an erasure of {@code person}: an identity with a team ID counts at each address of that team, with
     * the sources that name the person there. It leaves out an address where another account that someone signed in to
     * links the same person. Never export or show rows from this scope: the server itself states its team ID.
     */
    PersonScope atEveryAddress(PersonScope person);

    /**
     * The accounts that link the same user of the same team at another address, for a choice that only withholds data.
     * Never sign in, link or read data for the person through them. Empty without a team ID.
     */
    List<Long> accountsAtOtherAddresses(PersonIdentity identity);
}
