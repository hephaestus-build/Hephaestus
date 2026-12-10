package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

public interface PersonIdentityResolver {
    /** The most provider identities that one {@link #resolve} call accepts. */
    int MAX_SUPPLIED_IDENTITIES = 32;

    record Provider(long id, String type, String serverUrl) {}

    List<Provider> providers();

    /** Exact linked ownership, including retained disabled links; conflicting owners are refused. */
    Optional<Long> accountFor(PersonIdentity identity);

    /**
     * Every account that the exact identity links to, with no conflict refusal, so that a check can refuse when any of
     * them refuses. Equivalent provider spellings and retained disabled links count. For an identity in a team, a link
     * of the same subject that names no team counts too.
     */
    Set<Long> linkedAccounts(PersonIdentity identity);

    PersonScope resolve(@Nullable Long accountId, List<PersonIdentity> identities);
}
