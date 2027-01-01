package de.tum.cit.aet.hephaestus.context.integrations.gitlab.queries.people;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Member;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.MembershipOrigin;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Place;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.queries.people.GitLabPeopleAnswers.GitLabAccountRoleDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.queries.people.GitLabPeopleAnswers.GitLabMemberDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.queries.people.GitLabPeopleAnswers.GitLabMembershipDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.queries.people.GitLabPeopleAnswers.GitLabMembershipsDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.queries.people.GitLabPeopleAnswers.WorkspaceGitLabGroupDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.queries.people.GitLabPeopleAnswers.WorkspaceGitLabProjectDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolGroups;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolGroups.MemberQuery;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolGroups.View;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Groups and projects of GitLab as the caller sees them. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
class GitLabPeople {
    static final String GROUP = "GROUP";
    static final String SUBGROUP = "SUBGROUP";
    private static final String PROJECT = "PROJECT";

    private final ToolGroups groups;
    private final GitLabPlaces places;

    public List<WorkspaceGitLabGroupDTO> groups(long workspaceId) {
        var view = view(workspaceId);
        Set<String> hidden = view.reader().admin() ? places.hidden(workspaceId) : Set.of();
        return groups(view).stream()
                .map(place -> new WorkspaceGitLabGroupDTO(
                        ToolGroups.storedId(place.key()),
                        ToolGroups.name(place),
                        path(place),
                        parent(view, place),
                        ToolGroups.server(place),
                        place.reference().url(),
                        place.reference().avatarUrl(),
                        place.peopleReadable(),
                        view.reader().admin() ? hidden.contains(place.key()) : null))
                .toList();
    }

    public List<WorkspaceGitLabProjectDTO> projects(long workspaceId) {
        var view = view(workspaceId);
        return view.of(PROJECT).stream()
                .map(place -> {
                    var coverage = place.coverage();
                    return new WorkspaceGitLabProjectDTO(
                            ToolGroups.storedId(place.key()),
                            ToolGroups.name(place),
                            path(place),
                            parent(view, place),
                            ToolGroups.server(place),
                            place.reference().url(),
                            coverage == null ? null : coverage.lastReadAt(),
                            coverage != null && coverage.complete());
                })
                .toList();
    }

    public CursorPageDTO<GitLabMemberDTO> members(long workspaceId, String id, MemberQuery query) {
        var view = view(workspaceId);
        return members(view, group(view, id), query);
    }

    public CursorPageDTO<GitLabMemberDTO> projectMembers(long workspaceId, String id, MemberQuery query) {
        var view = view(workspaceId).repository(PROJECT, id);
        return members(view, view.one("Project", id, view.of(PROJECT), p -> ToolGroups.storedId(p.key())), query);
    }

    private CursorPageDTO<GitLabMemberDTO> members(View view, Place place, MemberQuery query) {
        return groups.members(
                view,
                place,
                query,
                (person, memberships) -> new GitLabMemberDTO(
                        person,
                        memberships.stream()
                                .map(membership -> new GitLabAccountRoleDTO(
                                        membership.person().key(),
                                        groups.role(view, membership),
                                        membership.origin(),
                                        from(membership),
                                        membership.expiresAt()))
                                .toList()));
    }

    public List<GitLabMembershipsDTO> memberships(long workspaceId, List<String> people) {
        var view = view(workspaceId);
        return groups.memberships(view, people).stream()
                .map(account -> new GitLabMembershipsDTO(
                        account.personKey(),
                        account.accountKey(),
                        account.memberships().stream()
                                .filter(membership -> membership.origin() != MembershipOrigin.INHERITED)
                                .map(membership -> new GitLabMembershipDTO(
                                        ToolGroups.storedId(membership.placeKey()),
                                        groups.role(view, membership),
                                        membership.origin(),
                                        from(membership),
                                        membership.expiresAt()))
                                .toList()))
                .toList();
    }

    public void hideGroup(long workspaceId, String id, boolean hidden) {
        var group = group(view(workspaceId), id);
        if (!places.hide(workspaceId, Long.parseLong(ToolGroups.storedId(group.key())), hidden))
            throw new EntityNotFoundException("Group", id);
    }

    private View view(long workspaceId) {
        return groups.view(workspaceId, IntegrationKind.GITLAB);
    }

    private static List<Place> groups(View view) {
        return Stream.concat(view.of(GROUP).stream(), view.of(SUBGROUP).stream())
                .toList();
    }

    private static Place group(View view, String id) {
        return view.one("Group", id, groups(view), place -> ToolGroups.storedId(place.key()));
    }

    private static @Nullable String parent(View view, Place place) {
        var parent = view.parent(place);
        return parent == null ? null : ToolGroups.storedId(parent.key());
    }

    private static @Nullable String from(Member membership) {
        var source = membership.grantedBy();
        return source == null ? null : ToolGroups.storedId(source);
    }

    private static String path(Place place) {
        return Objects.requireNonNullElse(place.reference().path(), "");
    }
}
