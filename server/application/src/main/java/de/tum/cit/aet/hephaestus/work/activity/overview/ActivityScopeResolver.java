package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.accounts.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.spi.ActivityScmFacts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import java.text.Collator;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Resolves workspace membership for open work. */
@Service
@RequiredArgsConstructor
class ActivityScopeResolver {

    static final Collator NAMES = Collator.getInstance(Locale.ROOT);
    static final Comparator<User> BY_NAME = Comparator.comparing(
                    (User user) -> user.getName() != null ? user.getName() : user.getLogin(), NAMES)
            .thenComparing(User::getLogin, NAMES);

    private final GitProviderRegistry actors;
    private final WorkspaceProviderAccounts workspaces;
    private final ActivityScmFacts scm;

    /** A member of the workspace by login, including one hidden from workspace activity. */
    @Transactional(readOnly = true)
    public User member(ActivityScope selected, String login) {
        if (selected.imports().isEmpty()) throw new EntityNotFoundException("Member", login);
        return scm.member(selected.workspaceId(), login, selected.source().providerId())
                .orElseThrow(() -> new EntityNotFoundException("Member", login));
    }

    long ownActor(ActivityScope scope) {
        if (scope.imports().isEmpty()) {
            return CurrentScmIdentityHolder.getUserId()
                    .orElseThrow(() -> new EntityNotFoundException("SCM identity", "current account"));
        }
        return ownActor(scope.source().providerId());
    }

    long ownActor(long providerId) {
        var verified = CurrentScmIdentityHolder.getAccountActorIds();
        var matches = actors.actors(verified).values().stream()
                .filter(actor -> actor.providerId() == providerId && verified.contains(actor.actorId()))
                .toList();
        if (matches.size() != 1) throw new EntityNotFoundException("SCM identity", "current account");
        return matches.getFirst().actorId();
    }

    long providerOf(long userId) {
        var actor = actors.actors(Set.of(userId)).get(userId);
        if (actor == null) throw new EntityNotFoundException("SCM identity", "current account");
        return actor.providerId();
    }

    /**
     * The workspace's teams the member is in, hidden or not: hiding a team shapes workspace activity, not what
     * the member is asked to do. On GitHub a sub-team's members are its parent's members too: {@code Team.members}
     * defaults to {@code membership: ALL}, and the team sync stores what it lists.
     *
     * @see <a href="https://docs.github.com/en/graphql/reference/objects#team">GitHub Team.members</a>
     */
    @Transactional(readOnly = true)
    public List<Team> memberTeams(long workspaceId, long connectionId, long userId) {
        Set<Long> workspaceTeamIds = workspaceTeams(workspaceId, connectionId).stream()
                .map(Team::getId)
                .collect(Collectors.toSet());
        return scm.userWithTeams(userId).stream()
                .flatMap(user -> user.getTeamMemberships().stream())
                .map(membership -> membership.getTeam())
                .filter(team -> team != null && workspaceTeamIds.contains(team.getId()))
                .toList();
    }

    private List<Team> workspaceTeams(long workspaceId, long connectionId) {
        return workspaces
                .organizationId(workspaceId, connectionId)
                .map(scm::organizationTeams)
                .orElse(List.of());
    }
}
