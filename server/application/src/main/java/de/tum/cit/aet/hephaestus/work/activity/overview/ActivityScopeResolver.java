package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.spi.ActivityScmFacts;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamSettingsService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceActorSelector;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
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

    private final WorkspaceActorSelector actorSelector;
    private final WorkspaceQueries workspaces;
    private final ActivityScmFacts scm;
    private final WorkspaceTeamSettingsService teamSettings;
    private final WorkspaceAccessService access;

    /** A member of the workspace by login, including one hidden from workspace activity. */
    @Transactional(readOnly = true)
    public User member(long workspaceId, String login) {
        return actorSelector
                .connectedProviderId(workspaceId)
                .flatMap(providerId -> scm.member(workspaceId, login, providerId))
                .orElseThrow(() -> new EntityNotFoundException("Member", login));
    }

    /**
     * The visible workspace teams that {@code member} is in. On GitHub a subteam's members are its parent's
     * members too: {@code Team.members}
     * defaults to {@code membership: ALL}, and the team sync stores what it lists.
     *
     * @see <a href="https://docs.github.com/en/graphql/reference/objects#team">GitHub Team.members</a>
     */
    @Transactional(readOnly = true)
    public List<Team> memberTeams(long workspaceId, User member) {
        var organization = workspaces.organizationId(workspaceId);
        if (organization.isEmpty()) return List.of();
        long organizationId = organization.orElseThrow();
        Set<Long> excluded =
                access.isAdmin() ? Set.of() : teamSettings.getExcludedTeamIds(workspaceId, organizationId, true);
        Set<Long> workspaceTeamIds = scm.organizationTeams(organizationId).stream()
                .map(Team::getId)
                .filter(id -> !excluded.contains(id))
                .collect(Collectors.toSet());
        return member.getTeamMemberships().stream()
                .map(membership -> membership.getTeam())
                .filter(team -> team != null && workspaceTeamIds.contains(team.getId()))
                .toList();
    }
}
