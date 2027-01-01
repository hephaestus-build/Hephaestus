package de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.Group;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.GroupRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.group.WorkspaceGroupRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmReadTarget;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Which workspace may remove what a project no longer lists. */
@Component
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class GitLabProjectWriteAccess {
    private final ActiveConnections sources;
    private final RepositorySources repositorySources;
    private final GroupRepository groups;
    private final WorkspaceGroupRepository workspaceGroups;
    private final ConnectedProjectRepository connected;
    private final OwnerScope owners;

    /**
     * Whether the workspace may apply a destructive diff to the project: it connects the project, which lies inside the
     * group that it holds. Another workspace on the same group reads it with its own, possibly narrower, credentials, and
     * what those miss proves nothing. Callers check again inside the write, since a listing can outlast the answer.
     */
    @Transactional(readOnly = true)
    public boolean mayWrite(long workspaceId, Project project) {
        owners.keepWorkspaceJob(workspaceId);
        long providerId = project.getProviderId();
        return ScmReadTarget.active(sources, workspaceId, IntegrationKind.GITLAB)
                .filter(source -> ScmReadTarget.providerId(repositorySources, workspaceId, IntegrationKind.GITLAB)
                        .filter(connectedProvider -> connectedProvider == providerId)
                        .isPresent())
                .filter(source -> connected
                        .findIdCovering(workspaceId, source.connectionId(), project.getId())
                        .isPresent())
                .flatMap(source -> writtenGroupPath(workspaceId, source, providerId))
                .filter(groupPath -> GitLabConnectionReads.contains(groupPath, project.getPathWithNamespace()))
                .isPresent();
    }

    /** The path of the group the workspace holds. Without one, the connected path, unless another workspace holds it. */
    private Optional<String> writtenGroupPath(long workspaceId, ActiveConnection source, long providerId) {
        var held = workspaceGroups.findByWorkspaceIdAndConnectionId(workspaceId, source.connectionId());
        if (held.isPresent()) {
            return groups.findById(held.get().getGroupId())
                    .filter(group -> group.getProviderId() == providerId)
                    .map(Group::getFullPath);
        }
        return Optional.ofNullable(source.accountPath())
                .filter(path -> GroupFacts.groupOf(source)
                        .flatMap(nativeId -> groups.findByConnectionIdAndProviderIdAndNativeId(
                                source.connectionId(), providerId, nativeId))
                        .flatMap(group -> workspaceGroups.findByGroupId(group.getId()))
                        .isEmpty());
    }
}
