package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.List;
import java.util.Set;

/** The sources that name a person, for the person's scope. The module that holds the sources answers. */
public interface PersonSourceIdentityContributor {
    PersonSourceScope scope();

    Set<String> itemKinds();

    /**
     * Instance-wide source ids, selected only through verified native identities or stable user
     * keys.
     */
    List<Long> sourceIds(PersonScope person);
}
