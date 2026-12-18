package de.tum.cit.aet.hephaestus.core.auth.spi;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import java.util.List;
import java.util.Optional;

public interface PeopleRegistry {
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

    long claim(PersonIdentity identity);
}
