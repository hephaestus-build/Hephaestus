package de.tum.cit.aet.hephaestus.work.integrations.gitlab.group;

import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants.extractNumericId;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabMembershipEvidence;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.common.RepeatedOutage;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmReadTarget;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;

/**
 * Reads the connected group, every group below it and the members of each one, and stores them. It holds no
 * database connection while it asks GitLab: each write is its own short transaction under the connection of the read.
 *
 * <p>An incomplete answer removes nothing. A group goes only after the whole tree was listed, and a member only
 * after all three lists of the group's members were read to their end.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class GroupSync {

    private static final Logger log = LoggerFactory.getLogger(GroupSync.class);
    private static final String GROUP_ID = "gid://gitlab/Group/";
    private static final int GROUP_PAGE_SIZE = 20;

    /** GitLab's list of a group's members by relation, and the origin that each relation is stored as. */
    private static final Map<String, MemberOrigin> ORIGINS = Map.of(
            "DIRECT",
            MemberOrigin.DIRECT,
            "INHERITED",
            MemberOrigin.INHERITED,
            "SHARED_FROM_GROUPS",
            MemberOrigin.INVITED);

    private final GitLabListReader lists;
    private final GitLabGraphQlClientProvider clients;
    private final GitLabGraphQlResponseHandler responses;
    private final GitLabSyncProperties properties;
    private final GitLabUserService users;
    private final Groups groups;
    private final WorkspaceGroupRepository workspaceGroups;
    private final GroupWorkspaceMembers workspaceMembers;
    private final ActiveConnections connections;
    private final RepositorySources repositorySources;
    private final SourceWrites sourceWrites;

    /**
     * What one sync did.
     *
     * @param groups   the groups that GitLab listed and this sync stored
     * @param complete whether GitLab listed the whole tree and all members of each group
     * @param root     the connected group as this sync stored it, or null when it stored none
     * @param rootWhole whether GitLab listed every member of the connected group
     */
    public record Result(
            int groups, boolean complete, @Nullable Group root, boolean rootWhole) {
        static final Result NOTHING = new Result(0, false, null, false);
    }

    /**
     * Stores the groups and members of the workspace's connected group.
     *
     * @throws ConnectionEndedException as {@link SourceWrites#againAfterRenewal} throws it; no later answer is stored
     */
    public Result sync(long workspaceId) {
        return sourceWrites.againAfterRenewal(workspaceId, IntegrationKind.GITLAB, () -> read(workspaceId));
    }

    private Result read(long workspaceId) {
        SourceGrant grant = sourceWrites.begin(workspaceId, IntegrationKind.GITLAB);
        ActiveConnection connection = ScmReadTarget.active(connections, workspaceId, IntegrationKind.GITLAB)
                .orElse(null);
        Long rootNativeId =
                connection == null ? null : GroupFacts.groupOf(connection).orElse(null);
        Long providerId = ScmReadTarget.providerId(repositorySources, workspaceId, IntegrationKind.GITLAB)
                .orElse(null);
        String rootPath = connection == null ? null : connection.accountPath();
        if (rootNativeId == null || providerId == null || rootPath == null || rootPath.isBlank()) {
            log.warn("Skipped group sync: reason=noConnectedGroup, workspaceId={}", workspaceId);
            return Result.NOTHING;
        }

        // The root comes with each page of its descendants, so the parent check of the list proves it too.
        var root = new AtomicReference<Groups.@Nullable Seen>();
        var listed = new ArrayList<Groups.Seen>();
        Stop stop = lists.eachPage(
                workspaceId,
                new GitLabListReader.Query<>(
                        "GetGroupDescendants",
                        Map.of("fullPath", rootPath),
                        "group",
                        GROUP_ID + rootNativeId,
                        "descendantGroups",
                        GROUP_PAGE_SIZE,
                        GroupSync::descendant),
                () -> Boolean.TRUE,
                (begun, page) -> {
                    if (root.get() == null) root.set(rootOf(page.response()));
                    listed.addAll(page.entries());
                });
        Groups.Seen rootSeen = root.get();
        if (rootSeen == null) {
            log.warn("Skipped group sync: reason=rootNotReadable, workspaceId={}, stop={}", workspaceId, stop);
            return Result.NOTHING;
        }
        boolean treeWhole = stop == null;

        var all = new ArrayList<Groups.Seen>(listed.size() + 1);
        all.add(rootSeen);
        all.addAll(listed);
        List<Group> stored = sourceWrites.write(grant, () -> groups.storeTopDown(providerId, all));
        Group storedRoot = stored.stream()
                .filter(group -> group.getNativeId().equals(rootNativeId))
                .findFirst()
                .orElseThrow();
        // Another workspace that holds this group reads it with its own access. What this one misses proves nothing.
        boolean holds = workspaceGroups
                .findByGroupId(storedRoot.getId())
                .map(link -> link.getWorkspaceId() == workspaceId)
                .orElse(true);

        boolean membersWhole = true;
        boolean rootWhole = false;
        HttpGraphQlClient client = clients.forScope(workspaceId, properties.graphqlTimeout());
        var outage = new RepeatedOutage();
        for (Group group : RepeatedOutage.inRandomOrder(stored)) {
            try {
                boolean groupWhole = syncMembers(client, grant, providerId, group, holds);
                membersWhole &= groupWhole;
                if (group.getNativeId().equals(rootNativeId)) rootWhole = groupWhole;
                outage.answered();
            } catch (SyncRunLostException | ConnectionEndedException lost) {
                throw lost;
            } catch (RuntimeException failed) {
                membersWhole = false;
                log.warn(
                        "Failed to sync members of group: groupId={}, error={}",
                        group.getId(),
                        failed.getClass().getSimpleName());
                outage.failed(failed);
                if (outage.endsThePass()) {
                    log.warn("Stopped group member sync: reason=twoFailedReadsInARow, workspaceId={}", workspaceId);
                    break;
                }
            }
        }

        if (treeWhole && holds) {
            var listedIds = all.stream().map(Groups.Seen::nativeId).toList();
            int removed = sourceWrites.write(grant, () -> groups.removeUnlistedBelow(storedRoot.getId(), listedIds));
            if (removed > 0)
                log.info(
                        "Removed groups that GitLab no longer lists: rootId={}, removed={}",
                        storedRoot.getId(),
                        removed);
        }
        applyWorkspaceMembers(grant, storedRoot, rootWhole);
        boolean complete = treeWhole && membersWhole;
        log.info("Synced groups: workspaceId={}, groups={}, complete={}", workspaceId, stored.size(), complete);
        return new Result(stored.size(), complete, storedRoot, rootWhole);
    }

    /** Applies the workspace's members again, after the sync of the projects also stored who is in a project. */
    public void applyProjectMembers(long workspaceId, Result groupsRead) {
        Group root = groupsRead.root();
        if (root == null) return;
        applyWorkspaceMembers(sourceWrites.begin(workspaceId, IntegrationKind.GITLAB), root, groupsRead.rootWhole());
    }

    /** The groups are stored, so a failure here leaves the workspace's members to the next sync. */
    private void applyWorkspaceMembers(SourceGrant grant, Group root, boolean rootWhole) {
        try {
            workspaceMembers.synced(grant.connection(), root, rootWhole);
        } catch (SyncRunLostException | ConnectionEndedException lost) {
            throw lost;
        } catch (RuntimeException failed) {
            log.error("Failed to sync workspace members from groups: groupId={}", root.getId(), failed);
        }
    }

    /**
     * Stores the members of one group, each once for every way into it. Nobody is removed unless all three lists were
     * read whole, every named person could be stored, and this workspace holds the connected group.
     *
     * @return whether the stored members now equal GitLab's
     */
    private boolean syncMembers(
            HttpGraphQlClient client, SourceGrant grant, long providerId, Group group, boolean holds) {
        Optional<GitLabMembershipEvidence> read = GitLabMembershipEvidence.read(
                client, clients, responses, grant.workspaceId(), group.getFullPath(), group.getNativeId());
        if (read.isEmpty()) return false;
        var relations = read.get().relations();
        return sourceWrites.write(grant, () -> {
            var members = new ArrayList<Groups.Member>();
            boolean everyone = true;
            for (var relation : ORIGINS.entrySet()) {
                MemberOrigin origin = relation.getValue();
                for (var grantOfUser :
                        relations.getOrDefault(relation.getKey(), Map.of()).values()) {
                    if (users.isErased(grantOfUser.user(), providerId)) continue;
                    User user = users.findOrCreateUser(grantOfUser.user(), providerId);
                    // An erasure admitted after the first check leaves no row to store: still an erased person.
                    if (user == null && users.isErased(grantOfUser.user(), providerId)) continue;
                    if (user == null) {
                        everyone = false;
                        continue;
                    }
                    members.add(new Groups.Member(
                            user,
                            origin,
                            grantOfUser.role(),
                            origin == MemberOrigin.DIRECT ? null : grantOfUser.groupId(),
                            grantOfUser.expiresAt()));
                }
            }
            if (everyone && holds) {
                groups.replaceMembers(group.getId(), members);
                return true;
            }
            groups.addMembers(group.getId(), members);
            return false;
        });
    }

    private static Groups.@Nullable Seen rootOf(ClientGraphQlResponse response) {
        Map<String, Object> group = response.field("group").getValue();
        return group == null ? null : seen(group, false);
    }

    /** A group below the root. One whose parent GitLab does not name would be stored as a group without a parent. */
    private static Groups.@Nullable Seen descendant(Map<String, Object> node) {
        return seen(node, true);
    }

    private static Groups.@Nullable Seen seen(Map<String, Object> node, boolean needsParent) {
        Long nativeId = groupId(node.get("id"));
        if (nativeId == null || !(node.get("fullPath") instanceof String fullPath) || fullPath.isBlank()) return null;
        Long parentNativeId = node.get("parent") instanceof Map<?, ?> parent ? groupId(parent.get("id")) : null;
        if (needsParent && parentNativeId == null) return null;
        return new Groups.Seen(
                nativeId,
                parentNativeId,
                fullPath,
                text(node.get("name")),
                text(node.get("description")),
                text(node.get("webUrl")),
                text(node.get("avatarUrl")),
                text(node.get("visibility")),
                null);
    }

    private static @Nullable Long groupId(@Nullable Object globalId) {
        if (!(globalId instanceof String id) || !id.startsWith(GROUP_ID)) return null;
        try {
            return extractNumericId(id);
        } catch (IllegalArgumentException notAnId) {
            return null;
        }
    }

    private static @Nullable String text(@Nullable Object value) {
        return value instanceof String text ? text : null;
    }
}
