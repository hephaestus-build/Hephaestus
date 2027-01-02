package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public interface PersonIdentityResolver {
    /** The most provider identities that one {@link #resolve} call accepts. */
    int MAX_SUPPLIED_IDENTITIES = 32;

    record Provider(long id, String type, ServerAddress server) {
        public Provider(long id, String type, String serverUrl) {
            this(id, type, ServerAddress.forProvider(type, serverUrl));
        }
    }

    List<Provider> providers();

    /** The providers of the identities of {@code person}. */
    List<Provider> providersOf(PersonScope person);

    /** Exact linked ownership, including retained disabled links; conflicting owners are refused. */
    Optional<Long> accountFor(PersonIdentity identity);

    PersonScope resolve(@Nullable Long accountId, List<PersonIdentity> identities);
}
