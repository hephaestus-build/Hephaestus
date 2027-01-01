package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * The rows of one source-control tool that a write can store again for an erased person: a write whose trigger ran
 * before the erasure committed can still land. They are the memberships of a person, the links to an item, and the
 * authors of its texts. The profile, the people of an item and the item events belong to no tool.
 */
public interface ToolPersonRows {
    /** One store for each kind of row, as the erasure of a person uses it. Each checks again that a row names the person. */
    List<PersonDataContributor> stores();

    /** Those of the users that a row of {@link #stores} names. */
    Set<Long> named(Collection<Long> userIds);
}
