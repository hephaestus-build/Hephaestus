package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.util.Collection;
import java.util.Set;

/** What the people behind copied words chose about AI, read now. */
public interface PersonAiChoices {
    /**
     * Whether a capture would refuse the own words of one of {@code people} now: their account chose No AI, they are or
     * were erased, or their identity links name more than one account. A blocked account refuses nothing by that. An
     * account counts with each identity that it links, disabled links included, and the choice of a person with a team ID
     * counts at every address of that team.
     */
    boolean anyRefusesAi(Collection<PersonCopyIdentity> people);

    /**
     * Those of {@code people} for whom {@link #anyRefusesAi} is true. It also answers for a tool whose words no capture
     * copies. A person whose provider does not exist refuses.
     */
    Set<PersonIdentity> refusing(Collection<PersonIdentity> people);

    /**
     * The writers whose words a new document read can use. The provider must exist. Unlinked writers have no
     * account choice. A linked account must also be active or unclaimed. This never grants a reader access.
     */
    Set<PersonCopyIdentity> permittedWriters(Collection<PersonCopyIdentity> people);

    /** Holds the linked accounts until the caller finishes writing. A concurrent choice makes this call retry. */
    boolean anyRefusesAiHeld(Collection<PersonCopyIdentity> people);
}
