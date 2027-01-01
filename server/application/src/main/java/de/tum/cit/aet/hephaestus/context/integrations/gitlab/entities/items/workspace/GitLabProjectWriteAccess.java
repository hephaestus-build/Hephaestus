package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmReadTarget;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.Group;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GroupRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.WorkspaceGroupRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Which workspace may remove what a project no longer lists. */
@Component
@RequiredArgsConstructor
public class GitLabProjectWriteAccess {
    private final ActiveConnections sources;
    private final RepositorySources repositorySources;
    private final GroupRepository groups;
    private final WorkspaceGroupRepository workspaceGroups;
    private final ConnectedProjectRepository connected;

    /**
     * Whether the workspace may apply a destructive diff to the project: it connects the project, which lies inside the
     * group that it holds. Another workspace on the same group reads it with its own, possibly narrower, credentials, and
     * what those miss proves nothing. Callers check again inside the write, since a listing can outlast the answer.
     */
    @Transactional(readOnly = true)
    public boolean mayWrite(long workspaceId, Project project) {
        long serverId = project.getServerId();
        return ScmReadTarget.active(sources, workspaceId, IntegrationKind.GITLAB)
                .filter(source -> ScmReadTarget.serverId(repositorySources, workspaceId, IntegrationKind.GITLAB)
                        .filter(connectedProvider -> connectedProvider == serverId)
                        .isPresent())
                .filter(source -> connected
                        .findIdCovering(workspaceId, source.connectionId(), project.getId())
                        .isPresent())
                .flatMap(source -> writtenGroupPath(workspaceId, source, serverId))
                .filter(groupPath -> GitLabConnectionReads.contains(groupPath, project.getPathWithNamespace()))
                .isPresent();
    }

    /** The path of the group the workspace holds. Without one, the connected path, unless another workspace holds it. */
    private Optional<String> writtenGroupPath(long workspaceId, ActiveConnection source, long serverId) {
        var held = workspaceGroups.findByWorkspaceIdAndConnectionId(workspaceId, source.connectionId());
        if (held.isPresent()) {
            return groups.findById(held.get().getGroupId())
                    .filter(group -> group.getServerId() == serverId)
                    .map(Group::getFullPath);
        }
        return Optional.ofNullable(source.accountPath())
                .filter(path -> GroupFacts.groupOf(source)
                        .flatMap(nativeId -> groups.findByConnectionIdAndServerIdAndNativeId(
                                source.connectionId(), serverId, nativeId))
                        .flatMap(group -> workspaceGroups.findByGroupId(group.getId()))
                        .isEmpty());
    }
}
