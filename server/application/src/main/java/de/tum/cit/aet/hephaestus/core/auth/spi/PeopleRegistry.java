package de.tum.cit.aet.hephaestus.core.auth.spi;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import java.util.Optional;

public interface PeopleRegistry {
    /** The identity's account, created unclaimed if it has none, or the reason it takes none now. */
    HumanAccount ensureHuman(PersonIdentity identity, String displayName);

    /**
     * The account that owns the identity now, without creating one or waiting for a lock. A disabled identity answers
     * none: its grants stay as they are, also when the provider stops listing it (#6185).
     */
    Optional<Long> findHuman(PersonIdentity identity);

    long claim(PersonIdentity identity);
}
