package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;

/** The people named by work that the caller may store. */
public interface ProviderPeople {
    /** Find or create the row for this key in the caller's transaction, without changing profile fields. */
    long idOf(PersonIdentity person);
}
