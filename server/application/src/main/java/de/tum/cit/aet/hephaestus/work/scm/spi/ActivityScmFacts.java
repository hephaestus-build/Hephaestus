package de.tum.cit.aet.hephaestus.work.scm.spi;

import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * The SCM mirror rows that activity records and shows. Activity rows reference mirrored users and repositories, and
 * its read models render them, so these are the mirror's entities; only the SCM module writes them.
 */
public interface ActivityScmFacts {
    Optional<User> user(long userId);

    /** The mirrored users among {@code userIds}; an unknown id has no element. */
    List<User> users(Collection<Long> userIds);

    /** A reference for an activity row's actor, without a read. */
    User userReference(long userId);

    /** A member of the workspace by login, including one hidden from workspace activity. */
    Optional<User> member(long workspaceId, String login, long providerId);

    /** The verified workspace actor and their mirrored team memberships. */
    Optional<User> userWithTeams(long userId);

    List<Team> organizationTeams(long organizationId);
}
