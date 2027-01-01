package de.tum.cit.aet.hephaestus.context.integrations.github.queries.people;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Member;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Place;
import de.tum.cit.aet.hephaestus.context.integrations.github.queries.people.GitHubPeopleAnswers.GitHubAccessDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.queries.people.GitHubPeopleAnswers.GitHubAccountRoleDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.queries.people.GitHubPeopleAnswers.GitHubMemberDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.queries.people.GitHubPeopleAnswers.GitHubMembershipDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.queries.people.GitHubPeopleAnswers.GitHubMembershipsDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.queries.people.GitHubPeopleAnswers.GitHubOrganizationDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.queries.people.GitHubPeopleAnswers.GitHubPermissionDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.queries.people.GitHubPeopleAnswers.GitHubRepositoryDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.queries.people.GitHubPeopleAnswers.GitHubTeamDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolGroups;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolGroups.MemberQuery;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolGroups.View;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Organizations, teams and repositories of GitHub as the caller sees them. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
class GitHubPeople {
    static final String ORGANIZATION = "ORGANIZATION";
    static final String TEAM = "TEAM";
    private static final String REPOSITORY = "REPOSITORY";

    private final ToolGroups groups;
    private final GitHubPlaces places;

    public List<GitHubOrganizationDTO> organizations(long workspaceId) {
        return view(workspaceId).of(ORGANIZATION).stream()
                .map(place -> new GitHubOrganizationDTO(
                        id(place),
                        ToolGroups.name(place),
                        Objects.requireNonNullElse(place.reference().path(), ""),
                        ToolGroups.server(place),
                        place.reference().url(),
                        place.reference().avatarUrl(),
                        place.peopleReadable()))
                .toList();
    }

    public List<GitHubTeamDTO> teams(long workspaceId) {
        var view = view(workspaceId);
        Set<String> hidden = view.reader().admin() ? places.hidden(workspaceId) : Set.of();
        return view.of(TEAM).stream()
                .map(place -> {
                    var parent = view.parent(place);
                    return new GitHubTeamDTO(
                            id(place),
                            ToolGroups.name(place),
                            organization(view, place),
                            parent != null && TEAM.equals(parent.kind()) ? id(parent) : null,
                            ToolGroups.server(place),
                            place.reference().url(),
                            place.peopleReadable(),
                            view.reader().admin() ? hidden.contains(place.key()) : null);
                })
                .toList();
    }

    public List<GitHubRepositoryDTO> repositories(long workspaceId) {
        var view = view(workspaceId);
        var teams = places.teamsByRepository(
                workspaceId,
                view.of(TEAM).stream().map(place -> Long.valueOf(id(place))).toList());
        return view.of(REPOSITORY).stream()
                .map(place -> {
                    var coverage = place.coverage();
                    return new GitHubRepositoryDTO(
                            id(place),
                            ToolGroups.name(place),
                            organization(view, place),
                            teams.getOrDefault(Long.valueOf(id(place)), List.of()).stream()
                                    .map(String::valueOf)
                                    .toList(),
                            ToolGroups.server(place),
                            place.reference().url(),
                            coverage == null ? null : coverage.lastReadAt(),
                            coverage != null && coverage.complete());
                })
                .toList();
    }

    public CursorPageDTO<GitHubAccessDTO> access(long workspaceId, String id, MemberQuery query) {
        var view = view(workspaceId).repository(REPOSITORY, id);
        return groups.members(
                view,
                view.one("Repository", id, view.of(REPOSITORY), GitHubPeople::id),
                query,
                (person, memberships) -> new GitHubAccessDTO(
                        person,
                        memberships.stream()
                                .map(member -> {
                                    var team = member.grantedBy();
                                    return new GitHubPermissionDTO(
                                            member.person().key(),
                                            groups.role(view, member),
                                            team == null ? null : ToolGroups.storedId(team));
                                })
                                .toList()));
    }

    public CursorPageDTO<GitHubMemberDTO> organizationMembers(long workspaceId, String id, MemberQuery query) {
        var view = view(workspaceId);
        return members(view, view.one("Organization", id, view.of(ORGANIZATION), GitHubPeople::id), query);
    }

    public CursorPageDTO<GitHubMemberDTO> teamMembers(long workspaceId, String id, MemberQuery query) {
        var view = view(workspaceId);
        return members(view, team(view, id), query);
    }

    private CursorPageDTO<GitHubMemberDTO> members(View view, Place place, MemberQuery query) {
        return groups.members(
                view,
                place,
                query,
                (person, memberships) -> new GitHubMemberDTO(
                        person,
                        memberships.stream()
                                .map(membership -> new GitHubAccountRoleDTO(
                                        membership.person().key(), groups.role(view, membership)))
                                .toList()));
    }

    public List<GitHubMembershipsDTO> memberships(long workspaceId, List<String> people) {
        var view = view(workspaceId);
        return groups.memberships(view, people).stream()
                .map(account -> new GitHubMembershipsDTO(
                        account.personKey(),
                        account.accountKey(),
                        memberships(view, account.memberships(), ORGANIZATION),
                        memberships(view, account.memberships(), TEAM)))
                .toList();
    }

    private List<GitHubMembershipDTO> memberships(View view, List<Member> memberships, String kind) {
        return memberships.stream()
                .filter(membership -> {
                    var place = view.find(membership.placeKey());
                    return place != null && kind.equals(place.kind());
                })
                .map(membership -> new GitHubMembershipDTO(
                        ToolGroups.storedId(membership.placeKey()), groups.role(view, membership)))
                .toList();
    }

    public void hideTeam(long workspaceId, String id, boolean hidden) {
        var team = team(view(workspaceId), id);
        if (!places.hide(workspaceId, Long.parseLong(id(team)), hidden)) throw new EntityNotFoundException("Team", id);
    }

    private View view(long workspaceId) {
        return groups.view(workspaceId, IntegrationKind.GITHUB);
    }

    private static Place team(View view, String id) {
        return view.one("Team", id, view.of(TEAM), GitHubPeople::id);
    }

    private static @Nullable String organization(View view, Place place) {
        var at = view.parent(place);
        while (at != null && !ORGANIZATION.equals(at.kind())) at = view.parent(at);
        return at == null ? null : id(at);
    }

    private static String id(Place place) {
        return ToolGroups.storedId(place.key());
    }
}
