package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.RepositorySelectionChangedException;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabGroupProjects;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.Group;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.GroupRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.WorkspaceGroupRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** The projects that GitLab shows to a connection. It opens no transaction, because it asks GitLab. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class AvailableProjects {
    private final ActiveConnections active;
    private final GitLabCalls gitlab;
    private final GitLabGroupProjects listing;
    private final GroupRepository groups;
    private final WorkspaceGroupRepository workspaceGroups;

    /**
     * @param groupId a group in Hephaestus that is in the group of the connection, or null for all of them
     * @param included the IDs in GitLab of the projects to leave out
     */
    CursorPageDTO<AvailableProjectDTO> page(
            long workspaceId,
            long connectionId,
            @Nullable String query,
            @Nullable Long groupId,
            @Nullable String cursor,
            Set<String> included) {
        var source = active.findForRequests(workspaceId, connectionId).orElseThrow(ConnectionProjectService::ended);
        var root = source.accountPath();
        if (root == null) throw ConnectionProjectService.ended();
        var group = groupId == null ? root : groupPath(workspaceId, connectionId, root, groupId);
        try {
            var page = listing.listGroupProjects(
                    gitlab.ofWorkspace(workspaceId, source.fencingToken()), group, cursor, query);
            return new CursorPageDTO<>(
                    page.content().stream()
                            .filter(project -> !included.contains(Long.toString(project.id())))
                            .map(project -> new AvailableProjectDTO(
                                    Long.toString(project.id()),
                                    project.fullPath(),
                                    ConnectionProjectDTO.groupOf(project.fullPath())))
                            .toList(),
                    page.nextCursor());
        } catch (ConnectionEndedException changed) {
            throw new RepositorySelectionChangedException(changed);
        }
    }

    private String groupPath(long workspaceId, long connectionId, String root, long groupId) {
        var held = workspaceGroups
                .findByWorkspaceIdAndConnectionId(workspaceId, connectionId)
                .flatMap(own -> groups.findById(own.getGroupId()))
                .map(Group::getServerId);
        return groups.findById(groupId)
                .filter(group -> held.isPresent() && held.get().equals(group.getServerId()))
                .map(Group::getFullPath)
                .filter(path -> path.equalsIgnoreCase(root) || GitLabGroupProjects.isInside(root, path))
                .orElseThrow(() -> new EntityNotFoundException("GitLab group", groupId));
    }
}
