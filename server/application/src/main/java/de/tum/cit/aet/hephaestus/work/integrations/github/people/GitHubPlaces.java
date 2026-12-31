package de.tum.cit.aet.hephaestus.work.integrations.github.people;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.workspace.place.StoredAccount;
import de.tum.cit.aet.hephaestus.work.scm.workspace.place.ToolPlaces;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** GitHub's organizations and teams. A team stands in its parent team or in its organization. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class GitHubPlaces implements ToolPlaces {
    private static final String ORGANIZATION = "organization";
    private static final String TEAM = "team";

    private final GitHubPlaceRepository stored;
    private final OwnerScope owners;

    @Override
    public IntegrationKind tool() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public List<Group> groups(long workspaceId, long accountId, boolean hiddenToo) {
        var organizations = new HashMap<Long, GitHubPlaceRepository.Organization>();
        var groups = new ArrayList<Group>();
        for (var organization : stored.organizations(workspaceId, accountId)) {
            organizations.put(organization.getId(), organization);
            groups.add(new Group(
                    organization.getId(),
                    key(ORGANIZATION, organization.getId()),
                    GitHubPeople.ORGANIZATION,
                    "scm.organization",
                    Long.toString(organization.getNativeId()),
                    organization.getName(),
                    organization.getLogin(),
                    organization.getLogin(),
                    organization.getAvatarUrl(),
                    null,
                    organization.getProviderId(),
                    organization.getConnectionId(),
                    null,
                    organization.getMine()));
        }
        if (organizations.isEmpty()) return groups;
        for (var team : stored.teams(workspaceId, accountId, hiddenToo)) {
            var organization = organizations.get(team.getOrganizationId());
            if (organization == null) continue;
            var login = organization.getLogin();
            var parent = team.getParentId();
            groups.add(new Group(
                    team.getId(),
                    key(TEAM, team.getId()),
                    GitHubPeople.TEAM,
                    "scm.team",
                    Long.toString(team.getId()),
                    team.getName(),
                    login + "/" + team.getSlug(),
                    "orgs/" + login + "/teams/" + team.getSlug(),
                    null,
                    parent == null ? key(ORGANIZATION, organization.getId()) : key(TEAM, parent),
                    organization.getProviderId(),
                    organization.getConnectionId(),
                    TEAM,
                    team.getMine()));
        }
        return groups;
    }

    @Override
    public Set<Long> repositories(long workspaceId, Set<String> keys) {
        var teams = ids(TEAM, keys);
        return teams.length == 0
                ? Set.of()
                : stored.repositoriesOf(workspaceId, teams).stream()
                        .map(GitHubPlaceRepository.TeamRepository::getRepositoryId)
                        .collect(Collectors.toSet());
    }

    @Override
    public Set<Long> ownMembers(long workspaceId, Set<String> keys) {
        var teams = ids(TEAM, keys);
        return teams.length == 0 ? Set.of() : stored.ownMembers(workspaceId, teams);
    }

    @Override
    public List<Membership> members(long workspaceId, Set<String> keys) {
        var organizations = ids(ORGANIZATION, keys);
        var teams = ids(TEAM, keys);
        var repositories = ids("repository", keys);
        if (repositories.length > 0) {
            // Row security shows the readers of a repository only to a transaction that names the workspace.
            owners.ofWorkspaceJob(workspaceId);
            var readers = new ArrayList<Membership>();
            for (var row : stored.readers(workspaceId, repositories, teams)) {
                var team = row.getTeamId();
                readers.add(new Membership(
                        key("repository", row.getRepositoryId()),
                        row,
                        row.getPermission(),
                        null,
                        team == null ? null : key(TEAM, team),
                        null));
            }
            if (organizations.length > 0 || teams.length > 0)
                readers.addAll(groupMembers(workspaceId, organizations, teams));
            return readers;
        }
        if (organizations.length == 0 && teams.length == 0) return List.of();
        return groupMembers(workspaceId, organizations, teams);
    }

    private List<Membership> groupMembers(long workspaceId, Long[] organizations, Long[] teams) {
        return stored.members(workspaceId, organizations, teams).stream()
                .map(row -> new Membership(
                        key(row.getInTeam() ? TEAM : ORGANIZATION, row.getPlaceId()),
                        row,
                        row.getRole(),
                        null,
                        null,
                        null))
                .toList();
    }

    @Override
    public List<StoredAccount> actors(long workspaceId, Long[] issues, Long[] changes) {
        return stored.actors(workspaceId, issues, changes);
    }

    @Override
    public List<TeamRequest> teamRequests(long workspaceId, Set<Long> users) {
        if (users.isEmpty()) return List.of();
        return stored.teamRequests(workspaceId, users.toArray(Long[]::new)).stream()
                .map(row -> new TeamRequest(
                        row.getWorkId(), row.getRepositoryId(), row.getTeamId(), row.getTeam(), row.getConnectionId()))
                .toList();
    }

    /** The teams that have each repository. The caller passes only teams that its reader sees. */
    Map<Long, List<Long>> teamsByRepository(long workspaceId, Collection<Long> teams) {
        return stored.repositoriesOf(workspaceId, teams.toArray(Long[]::new)).stream()
                .collect(Collectors.groupingBy(
                        GitHubPlaceRepository.TeamRepository::getRepositoryId,
                        Collectors.mapping(GitHubPlaceRepository.TeamRepository::getTeamId, Collectors.toList())));
    }

    /** The keys of the teams that an admin hid. A team inside a hidden one is not in the answer. */
    Set<String> hidden(long workspaceId) {
        return stored.hidden(workspaceId).stream().map(id -> key(TEAM, id)).collect(Collectors.toSet());
    }

    /** The caller proves that the admin sees the team. Returns false if the workspace does not have it any more. */
    @Transactional
    public boolean hide(long workspaceId, long teamId, boolean hidden) {
        return stored.hide(workspaceId, teamId, hidden) > 0;
    }

    private static String key(String kind, long id) {
        return PlaceReader.key(IntegrationKind.GITHUB, kind, id);
    }

    private static Long[] ids(String kind, Set<String> keys) {
        var prefix = PlaceReader.key(IntegrationKind.GITHUB, kind, "");
        return keys.stream()
                .filter(key -> key.startsWith(prefix))
                .map(key -> Long.valueOf(key.substring(prefix.length())))
                .toArray(Long[]::new);
    }
}
