package de.tum.cit.aet.hephaestus.work.integrations.gitlab.group;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupResponse;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes groups and their members. A caller stores a group before the groups and projects below it, because a row
 * whose group is not there yet looks like a move, and a move ends the access that the old group gave.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class Groups {

    private final GroupRepository groups;
    private final GroupMemberRepository members;
    private final WorkspaceGroupRepository workspaceGroups;

    /**
     * What GitLab says about one group.
     *
     * @param parentNativeId GitLab's id of the parent, or null when GitLab does not show one
     */
    public record Seen(
            long nativeId,
            @Nullable Long parentNativeId,
            String fullPath,
            @Nullable String name,
            @Nullable String description,
            @Nullable String webUrl,
            @Nullable String avatarUrl,
            @Nullable String visibility,
            @Nullable Instant createdAt) {

        /** What GitLab says about the group of a project, or null when the answer misses its id, path or address. */
        public static @Nullable Seen of(@Nullable GitLabGroupResponse group) {
            if (group == null || group.id() == null || group.fullPath() == null || group.webUrl() == null) return null;
            Long nativeId = nativeIdOf(group.id());
            if (nativeId == null) return null;
            return new Seen(
                    nativeId,
                    group.parent() == null ? null : nativeIdOf(group.parent().id()),
                    group.fullPath(),
                    group.name() != null ? group.name() : group.fullPath(),
                    group.description(),
                    group.webUrl(),
                    group.avatarUrl(),
                    group.visibility(),
                    null);
        }

        /** What GitLab says about a group that an event names, or null when the answer cannot name the group. */
        static @Nullable Seen of(GitLabDescendantGroupResponse group) {
            Long nativeId = nativeIdOf(group.id());
            if (nativeId == null || group.fullPath() == null || group.name() == null || group.webUrl() == null) {
                return null;
            }
            return new Seen(
                    nativeId,
                    group.parent() == null ? null : nativeIdOf(group.parent().id()),
                    group.fullPath(),
                    group.name(),
                    group.description(),
                    group.webUrl(),
                    null,
                    group.visibility(),
                    null);
        }

        private static @Nullable Long nativeIdOf(@Nullable String globalId) {
            if (globalId == null) return null;
            try {
                return GitLabSyncConstants.extractNumericId(globalId);
            } catch (IllegalArgumentException notAnId) {
                return null;
            }
        }

        /** Whether GitLab shows no parent and the path has room for none. A path with a parent part has a hidden one. */
        boolean topLevel() {
            return parentNativeId == null && fullPath.indexOf('/') < 0;
        }

        int depth() {
            return (int) fullPath.chars().filter(c -> c == '/').count();
        }
    }

    /** One way a person has into a group or a project. */
    public record Member(
            User user,
            MemberOrigin origin,
            @Nullable String accessLevel,
            @Nullable Long fromGroupNativeId,
            @Nullable Instant expiresAt) {}

    /** Stores the groups, each one after its parent. */
    @Transactional
    public List<Group> storeTopDown(long providerId, Collection<Seen> seen) {
        return seen.stream()
                .sorted((a, b) -> Integer.compare(a.depth(), b.depth()))
                .map(group -> stored(providerId, group))
                .toList();
    }

    /** Stores one group. A parent that GitLab does not show says nothing about the stored one. */
    @Transactional
    public Group store(long providerId, Seen seen) {
        return stored(providerId, seen);
    }

    private Group stored(long providerId, Seen seen) {
        Group group = groups.findByProviderIdAndNativeId(providerId, seen.nativeId())
                .orElseGet(() -> {
                    groups.insertIfAbsent(providerId, seen.nativeId(), seen.fullPath(), seen.createdAt());
                    return groups.findByProviderIdAndNativeId(providerId, seen.nativeId())
                            .orElseThrow();
                });
        if (seen.parentNativeId() != null) {
            // A parent that is not stored yet proves no move: a list can stop before it, and a list of this group alone
            // never names it. The whole list of the group above decides whether this one left.
            groups.findByProviderIdAndNativeId(providerId, seen.parentNativeId())
                    .ifPresent(group::setParentGroup);
        } else if (seen.topLevel()) {
            group.setParentGroup(null);
        }
        group.setFullPath(seen.fullPath());
        group.setName(seen.name());
        if (seen.description() != null) group.setDescription(seen.description());
        if (seen.webUrl() != null) group.setWebUrl(seen.webUrl());
        if (seen.avatarUrl() != null) group.setAvatarUrl(seen.avatarUrl());
        if (seen.visibility() != null) group.setVisibility(seen.visibility());
        group.setLastSyncAt(Instant.now());
        return groups.saveAndFlush(group);
    }

    @Transactional(readOnly = true)
    public Optional<Group> find(long providerId, long nativeId) {
        return groups.findByProviderIdAndNativeId(providerId, nativeId);
    }

    /** Stores members that GitLab named. It removes nobody. */
    @Transactional
    public void addMembers(long groupId, Collection<Member> listed) {
        add(groupId, listed);
    }

    private void add(long groupId, Collection<Member> listed) {
        for (Member member : listed) {
            members.store(
                    groupId,
                    member.user().getId(),
                    member.origin().name(),
                    member.accessLevel(),
                    member.fromGroupNativeId(),
                    member.expiresAt());
        }
    }

    /** Makes the stored members of the group equal to a complete list of them. */
    @Transactional
    public int replaceMembers(long groupId, Collection<Member> wholeList) {
        add(groupId, wholeList);
        return members.deleteUnlisted(
                groupId,
                wholeList.stream()
                        .map(member ->
                                member.user().getId() + ":" + member.origin().name())
                        .toArray(String[]::new));
    }

    /** Makes the stored ways of one person into the group equal to those that GitLab reports now. */
    @Transactional
    public void replaceMember(long groupId, long userId, Collection<Member> reported) {
        add(groupId, reported);
        members.deleteOtherOrigins(
                groupId,
                userId,
                reported.stream().map(member -> member.origin().name()).toArray(String[]::new));
    }

    @Transactional
    public int removeMember(long groupId, long userId) {
        return members.deleteMember(groupId, userId);
    }

    /**
     * Deletes one group that GitLab deleted. The groups and projects below keep their rows. A group that a workspace
     * holds stays until that workspace lets it go.
     */
    @Transactional
    public void delete(long providerId, long nativeId) {
        groups.findByProviderIdAndNativeId(providerId, nativeId)
                .map(Group::getId)
                .filter(id -> workspaceGroups.findByGroupId(id).isEmpty())
                .ifPresent(id -> remove(List.of(id)));
    }

    /**
     * Deletes the stored groups below the root that a complete list of its groups did not name. A group that a
     * workspace holds, or that lies below one, only leaves the tree: the list of the held group decides about its row.
     */
    @Transactional
    public int removeUnlistedBelow(long rootGroupId, Collection<Long> listedNativeIds) {
        Long[] listed = listedNativeIds.toArray(Long[]::new);
        groups.detachUnlistedHeldBelow(rootGroupId, listed);
        return remove(groups.findUnlistedBelow(rootGroupId, listed));
    }

    /** The members go first: the database ends what they had through a group while its projects still name it. */
    private int remove(List<Long> ids) {
        if (ids.isEmpty()) return 0;
        Long[] gone = ids.toArray(Long[]::new);
        members.deleteAllOf(gone);
        groups.releaseProjects(gone);
        groups.releaseSubgroups(gone);
        return groups.deleteReleased(gone);
    }
}
