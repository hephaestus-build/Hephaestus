package de.tum.cit.aet.hephaestus.context.integrations.gitlab.queries.people;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place.StoredAccount;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place.ToolPlaces;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.MembershipOrigin;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** GitLab's groups. A connected group can lie below another one, so each group stands in its own parent. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitLabPlaces implements ToolPlaces {
    private static final String GROUP = "group";
    private static final String PREFIX = PlaceReader.key(IntegrationKind.GITLAB, GROUP, "");

    private final GitLabPlaceRepository stored;

    @Override
    public IntegrationKind tool() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public List<Group> groups(long workspaceId, long accountId, boolean hiddenToo) {
        return stored.groups(workspaceId, accountId, hiddenToo).stream()
                .map(group -> new Group(
                        group.getId(),
                        PREFIX + group.getId(),
                        group.getPath().contains("/") ? GitLabPeople.SUBGROUP : GitLabPeople.GROUP,
                        "scm.group",
                        Long.toString(group.getNativeId()),
                        group.getName(),
                        group.getPath(),
                        group.getPath(),
                        group.getAvatarUrl(),
                        group.getParentId() == null ? null : PREFIX + group.getParentId(),
                        group.getServerId(),
                        group.getConnectionId(),
                        GROUP,
                        group.getMine()))
                .toList();
    }

    @Override
    public Set<Long> repositories(long workspaceId, Set<String> keys) {
        var groups = ids(keys);
        return groups.length == 0 ? Set.of() : stored.projects(workspaceId, groups);
    }

    @Override
    public Set<Long> ownMembers(long workspaceId, Set<String> keys) {
        var groups = ids(keys);
        return groups.length == 0 ? Set.of() : stored.ownMembers(workspaceId, groups);
    }

    private static Long[] ids(Set<String> keys) {
        return ids(keys, PREFIX);
    }

    private static Long[] ids(Set<String> keys, String prefix) {
        return keys.stream()
                .filter(key -> key.startsWith(prefix))
                .map(key -> Long.valueOf(key.substring(prefix.length())))
                .toArray(Long[]::new);
    }

    @Override
    public List<Membership> members(long workspaceId, Set<String> keys) {
        var groups = ids(keys);
        var prefix = PlaceReader.key(IntegrationKind.GITLAB, "repository", "");
        var projects = ids(keys, prefix);
        var members = new ArrayList<Membership>();
        if (projects.length > 0) {
            for (var row : stored.projectMembers(workspaceId, projects)) {
                var source = row.getFromGroupId();
                members.add(new Membership(
                        prefix + row.getGroupId(),
                        row,
                        row.getAccessLevel(),
                        origin(row.getOrigin()),
                        source == null ? null : PREFIX + source,
                        row.getExpiresAt()));
            }
        }
        if (groups.length == 0) return members;
        members.addAll(stored.members(workspaceId, groups).stream()
                .map(row -> {
                    var origin = origin(row.getOrigin());
                    var key = PREFIX + row.getGroupId();
                    return new Membership(
                            key, row, row.getAccessLevel(), origin, grantedBy(row, origin, key), row.getExpiresAt());
                })
                .toList());
        return members;
    }

    /** "This group itself" is a fact of a direct membership. */
    private static @Nullable String grantedBy(
            GitLabPlaceRepository.Held row, @Nullable MembershipOrigin origin, String key) {
        if (origin == MembershipOrigin.DIRECT) return key;
        return row.getFromGroupId() == null ? null : PREFIX + row.getFromGroupId();
    }

    /** Null for {@code UNKNOWN}: GitLab did not say it, or no read has asked yet. */
    private static @Nullable MembershipOrigin origin(String stored) {
        return switch (stored) {
            case "DIRECT" -> MembershipOrigin.DIRECT;
            case "INHERITED" -> MembershipOrigin.INHERITED;
            case "INVITED" -> MembershipOrigin.INVITED;
            default -> null;
        };
    }

    @Override
    public List<StoredAccount> actors(long workspaceId, Long[] issues, Long[] changes) {
        return stored.actors(workspaceId, issues, changes);
    }

    /** GitLab asks only people for a review. */
    @Override
    public List<TeamRequest> teamRequests(long workspaceId, Set<Long> users) {
        return List.of();
    }

    /** The keys of the groups that an admin hid. A group inside a hidden one is not in the answer. */
    Set<String> hidden(long workspaceId) {
        return stored.hidden(workspaceId).stream().map(id -> PREFIX + id).collect(Collectors.toSet());
    }

    /** The caller proves that the admin sees the group. Returns false if the workspace does not have it any more. */
    @Transactional
    public boolean hide(long workspaceId, long groupId, boolean hidden) {
        return stored.hide(workspaceId, groupId, hidden) > 0;
    }
}
