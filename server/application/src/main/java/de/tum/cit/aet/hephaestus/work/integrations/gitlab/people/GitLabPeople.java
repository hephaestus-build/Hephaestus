package de.tum.cit.aet.hephaestus.work.integrations.gitlab.people;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.people.GitLabPeopleDTO.GitLabAccountRoleDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.people.GitLabPeopleDTO.GitLabMemberDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.people.GitLabPeopleDTO.GitLabMembershipDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.people.GitLabPeopleDTO.GitLabMembershipsDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.people.GitLabPeopleDTO.WorkspaceGitLabGroupDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.people.GitLabPeopleDTO.WorkspaceGitLabProjectDTO;
import de.tum.cit.aet.hephaestus.work.people.ToolGroups;
import de.tum.cit.aet.hephaestus.work.people.ToolGroups.View;
import de.tum.cit.aet.hephaestus.work.scm.workspace.place.TeamVisibility;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader.Member;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader.MembershipOrigin;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader.Place;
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
    private static final String GROUP = "GROUP";
    private static final String SUBGROUP = "SUBGROUP";
    private static final String PROJECT = "PROJECT";

    private final ToolGroups groups;
    private final TeamVisibility visibility;

    public List<WorkspaceGitLabGroupDTO> groups(long workspaceId) {
        var view = view(workspaceId);
        Set<String> hidden = view.reader().admin() ? visibility.hidden(workspaceId) : Set.of();
        return groups(view).stream()
                .map(place -> new WorkspaceGitLabGroupDTO(
                        id(place.key()),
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

    public CursorPageDTO<GitLabMemberDTO> members(
            long workspaceId,
            String id,
            @Nullable String q,
            @Nullable Boolean automated,
            @Nullable String cursor,
            int size) {
        var view = view(workspaceId);
        return groups.members(
                view,
                group(view, id),
                q,
                automated,
                cursor,
                size,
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
                                        id(membership.placeKey()),
                                        groups.role(view, membership),
                                        membership.origin(),
                                        from(membership),
                                        membership.expiresAt()))
                                .toList()))
                .toList();
    }

    public void hideGroup(long workspaceId, String id, boolean hidden) {
        if (!visibility.hide(workspaceId, group(view(workspaceId), id).key(), hidden))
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
        return view.one("Group", id, groups(view), place -> id(place.key()));
    }

    private static @Nullable String parent(View view, Place place) {
        var parent = view.parent(place);
        return parent == null ? null : id(parent.key());
    }

    private static @Nullable String from(Member membership) {
        var source = membership.grantedBy();
        return source == null ? null : id(source);
    }

    private static String path(Place place) {
        return Objects.requireNonNullElse(place.reference().path(), "");
    }

    /** A connected group and a subgroup are rows of two tables, so the same number can stand for one of each. */
    private static String id(String key) {
        var stored = ToolGroups.storedId(key);
        return key.startsWith("gitlab.team.") ? "subgroup-" + stored : stored;
    }
}
