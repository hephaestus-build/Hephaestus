package de.tum.cit.aet.hephaestus.context.entities.items.scm.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * The SCM mirror rows that activity records and shows. Activity rows reference mirrored users and repositories, and
 * its read models render them, so these are the mirror's entities; only the SCM module writes them.
 */
public interface ActivityScmFacts {
    Optional<ProviderUser> user(long userId);

    /** The mirrored users among {@code userIds}; an unknown id has no element. */
    List<ProviderUser> users(Collection<Long> userIds);

    /** A reference for an activity row's actor, without a read. */
    ProviderUser userReference(long userId);
}
