package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.adapter.OtherLinks;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectMemberRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderMembers;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLookup;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Makes the people of a connected group members of its workspace, and ends that when GitLab no longer lists them. */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class GroupWorkspaceMembers {

    private static final Logger log = LoggerFactory.getLogger(GroupWorkspaceMembers.class);

    private final GroupRosterQueries rosters;
    private final WorkspaceGroupRepository workspaceGroups;
    private final ProjectMemberRepository projectMembers;
    private final WorkspaceLookup workspaces;
    private final WorkspaceSyncStates states;
    private final ProviderSyncLocks syncLocks;
    private final ConnectionLocks locks;
    private final RepositorySourceLocks sourceLocks;
    private final ActiveConnections connections;
    private final GitProviderRegistry providers;
    private final OtherLinks otherLinks;
    private final SyncRunFence fence;

    /**
     * Applies the stored members after a sync of the groups.
     *
     * @param whole whether GitLab listed every member of the connected group. Only then do roles change and does a
     *              person leave whom no stored list names any more. A group below that GitLab did not list keeps its
     *              stored members.
     */
    @Transactional
    public void synced(ConnectionFencingToken grant, Group root, boolean whole) {
        Optional<ProviderSync> held = hold(grant, root, userIds(rosters.roster(root.getId())));
        if (held.isEmpty()) return;
        fence.check();
        // Read again: the locks were taken for people who can have left since.
        List<GroupRosterQueries.Entry> roster = rosters.roster(root.getId());
        ProviderMembers.Update update = whole
                ? new ProviderMembers.Complete(roster.stream()
                        .collect(Collectors.toMap(GroupRosterQueries.Entry::userId, GroupWorkspaceMembers::roleOf)))
                : new ProviderMembers.Incomplete(userIds(roster), Set.of());
        int members = sourceLocks.applyRoster(held.get(), grant, update);
        log.info(
                "Synced workspace members from groups: workspaceId={}, groupId={}, members={}, whole={}",
                held.get().workspaceId(),
                root.getId(),
                members,
                whole);
    }

    /** Applies what one person has now, after GitLab reported a change of that person. It touches nobody else. */
    @Transactional
    public void changed(ConnectionFencingToken grant, Group root, long userId) {
        hold(grant, root, Set.of(userId)).ifPresent(held -> apply(held, grant, root, userId));
    }

    /**
     * Applies that GitLab no longer names one person in the connected group. A project row whose way into the project
     * is not known can stand for the group that the person left, so it goes too. The next list of the project brings
     * back a row that the project gives itself; a stopped project has no next list, so its row stays away.
     */
    @Transactional
    public void left(ConnectionFencingToken grant, Group root, long userId) {
        hold(grant, root, Set.of(userId)).ifPresent(held -> {
            projectMembers.deleteUnexplainedBelow(root.getId(), userId);
            apply(held, grant, root, userId);
        });
    }

    private void apply(ProviderSync held, ConnectionFencingToken grant, Group root, long userId) {
        Map<Long, GroupRosterQueries.Entry> roster = rosters.roster(root.getId()).stream()
                .collect(Collectors.toMap(GroupRosterQueries.Entry::userId, entry -> entry));
        GroupRosterQueries.Entry entry = roster.get(userId);
        if (entry != null && entry.levelUnknown()) {
            log.info("Kept workspace member: reason=levelNotReadYet, userId={}", userId);
            return;
        }
        // The event speaks for this link only. While another link of the same person is listed, the full sync decides.
        if (entry == null && otherLinks.find(userId).stream().anyMatch(roster::containsKey)) {
            log.info("Kept workspace member: reason=anotherLinkListed, userId={}", userId);
            return;
        }
        Optional<ProviderMembers.Role> role = Optional.ofNullable(entry).map(GroupWorkspaceMembers::roleOf);
        boolean onlyLowers = role.isPresent() && !held.active();
        sourceLocks.applyRoster(
                held,
                grant,
                onlyLowers ? new ProviderMembers.AtMost(userId, role.get()) : new ProviderMembers.One(userId, role));
    }

    /** The people's locks before the workspace, and the workspace only while this connection may give memberships. */
    private Optional<ProviderSync> hold(ConnectionFencingToken grant, Group root, Set<Long> people) {
        Optional<ProviderSync> sync = workspaces
                .findMemberWorkspaceId(grant.connectionId())
                .flatMap(workspaceId -> syncLocks.lockUsers(workspaceId, people))
                .filter(held -> held.admits(grant.connectionId())
                        && locks.hold(held.workspaceId(), grant).isPresent()
                        && reads(held.workspaceId(), grant, root)
                        && !states.followsSelectedOnly(held.workspaceId(), grant.connectionId()));
        if (sync.isEmpty()) {
            log.info(
                    "Skipped workspace members: reason=connectionGivesNone, connectionId={}, groupId={}",
                    grant.connectionId(),
                    root.getId());
        }
        return sync;
    }

    /** Whether the connection reads exactly this group. GitLab gives a free path to another group, so no path counts. */
    private boolean reads(long workspaceId, ConnectionFencingToken grant, Group root) {
        var source = connections
                .findActive(workspaceId, grant.connectionId())
                .filter(active -> active.fencingToken().equals(grant))
                .orElse(null);
        if (root.getWorkspaceId() != workspaceId
                || root.getConnectionId() != grant.connectionId()
                || source == null
                || providers
                        .findServerId(source.kind().name(), source.serverUrl())
                        .filter(root.getServerId()::equals)
                        .isEmpty()) return false;
        Long linked = workspaceGroups
                .findByWorkspaceIdAndConnectionId(workspaceId, grant.connectionId())
                .map(WorkspaceGroup::getGroupId)
                .orElse(null);
        Long account = source.accountId();
        Long group = GroupFacts.groupOf(source).orElse(null);
        return (linked != null || account != null || group != null)
                && (linked == null || linked.equals(root.getId()))
                && (account == null || Objects.equals(account, root.getNativeId()))
                && (group == null || Objects.equals(group, root.getNativeId()));
    }

    private static ProviderMembers.Role roleOf(GroupRosterQueries.Entry entry) {
        return entry.admin() ? ProviderMembers.Role.ADMIN : ProviderMembers.Role.MEMBER;
    }

    private static Set<Long> userIds(List<GroupRosterQueries.Entry> roster) {
        return roster.stream().map(GroupRosterQueries.Entry::userId).collect(Collectors.toSet());
    }
}
