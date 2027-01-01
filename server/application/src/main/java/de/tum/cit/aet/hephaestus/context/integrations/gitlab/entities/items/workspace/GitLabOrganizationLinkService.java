package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmReadTarget;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.Group;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GroupRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.WorkspaceGroupRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class GitLabOrganizationLinkService {

    private static final Logger log = LoggerFactory.getLogger(GitLabOrganizationLinkService.class);

    private final WorkspaceRoots workspaces;
    private final GroupRepository groups;
    private final WorkspaceGroupRepository workspaceGroups;
    private final RepositorySources repositorySources;
    private final ActiveConnections sources;
    private final ConnectionLocks locks;
    private final RepositorySourceLocks sourceLocks;
    private final SyncRunFence fence;

    /**
     * The native ID of the group that the scope's active connection reads; empty without a connection. Only this ID
     * identifies the group: GitLab gives its path to another group once it is free.
     */
    @Transactional(readOnly = true)
    public Optional<Long> connectedGroupId(long scopeId) {
        return activeSource(scopeId).flatMap(GroupFacts::groupOf);
    }

    /** The scope's active connection, which names the group; empty without one. */
    @Transactional(readOnly = true)
    public Optional<ActiveConnection> connectedGroup(long scopeId) {
        return activeSource(scopeId);
    }

    private Optional<ActiveConnection> activeSource(long scopeId) {
        return ScmReadTarget.active(sources, scopeId, IntegrationKind.GITLAB);
    }

    /**
     * Stores the path that GitLab reported for the connected group, read with {@code fencingToken}, for the workspace
     * and the group at once.
     *
     * @return whether another path was stored before
     * @throws ConnectionEndedException when the connection ended or its token was replaced since the read
     */
    @Transactional
    public boolean storeGroupPath(long scopeId, ConnectionFencingToken fencingToken, String path) {
        String earlier = sources.findActive(scopeId, fencingToken.connectionId())
                .filter(source -> source.fencingToken().equals(fencingToken))
                .orElseThrow(() -> new ConnectionEndedException(scopeId))
                .accountPath();
        if (path.equals(earlier)) return false;
        // The change locks the workspace row, which comes before the row of the connection.
        workspaces.renameAccount(scopeId, fencingToken.connectionId(), path);
        long groupId = sourceLocks
                .recordGroupPath(scopeId, fencingToken, path)
                .orElseThrow(() -> new ConnectionEndedException(scopeId));
        fence.check();
        ScmReadTarget.serverId(repositorySources, scopeId, IntegrationKind.GITLAB)
                .flatMap(serverId ->
                        groups.findByConnectionIdAndServerIdAndNativeId(fencingToken.connectionId(), serverId, groupId))
                .ifPresent(group -> group.setFullPath(path));
        return true;
    }

    /** Gives the workspace the group that its connection reads, unless another workspace holds that group. */
    @Transactional
    public void link(Workspace workspace) {
        long workspaceId = workspace.getId();
        var source = activeSource(workspaceId).orElse(null);
        if (source == null
                || workspaceGroups
                        .findByWorkspaceIdAndConnectionId(workspaceId, source.connectionId())
                        .isPresent()) return;
        Group group = ScmReadTarget.serverId(repositorySources, workspaceId, IntegrationKind.GITLAB)
                .flatMap(serverId -> GroupFacts.groupOf(source)
                        .flatMap(nativeId -> groups.findByConnectionIdAndServerIdAndNativeId(
                                source.connectionId(), serverId, nativeId)))
                .orElse(null);
        if (group == null) return;
        if (workspaceGroups
                .findByGroupId(group.getId())
                .filter(held -> held.getWorkspaceId() != workspaceId)
                .isPresent()) {
            log.warn("Group already held by another workspace: groupId={}, workspaceId={}", group.getId(), workspaceId);
            return;
        }
        if (!workspaces.linkOrganization(workspaceId, source.connectionId(), group.getId())) {
            log.info(
                    "Skipped group link: reason=workspaceTakesNoLink, groupId={}, workspaceId={}",
                    group.getId(),
                    workspaceId);
            return;
        }
        if (locks.hold(workspaceId, source.fencingToken()).isEmpty()) {
            throw new ConnectionEndedException(workspaceId);
        }
        fence.check();
        log.info("Linked group to workspace: groupId={}, workspaceId={}", group.getId(), workspaceId);
    }
}
