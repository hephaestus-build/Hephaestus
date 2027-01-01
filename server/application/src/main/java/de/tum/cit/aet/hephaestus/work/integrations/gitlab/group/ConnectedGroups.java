package de.tum.cit.aet.hephaestus.work.integrations.gitlab.group;

import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceBoundPurge;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceRoots;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Which workspace holds which GitLab group, as other code asks for it. A group stands for an organization there. */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ConnectedGroups implements WorkspaceRoots.ToolOrganizations, WorkspaceBoundPurge {
    private final WorkspaceGroupRepository links;

    @Override
    public Optional<Long> workspaceOf(long organizationId) {
        return links.findByGroupId(organizationId).map(WorkspaceGroup::getWorkspaceId);
    }

    @Override
    public Map<Long, Long> linked(Map<Long, Long> connectionsByWorkspace) {
        if (connectionsByWorkspace.isEmpty()) return Map.of();
        Long[] ids = connectionsByWorkspace.keySet().toArray(Long[]::new);
        Long[] connections = Arrays.stream(ids).map(connectionsByWorkspace::get).toArray(Long[]::new);
        return links.linked(ids, connections).stream()
                .collect(Collectors.toMap(
                        WorkspaceGroupRepository.Link::workspaceId, WorkspaceGroupRepository.Link::groupId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Long> linkedTo(long workspaceId) {
        return links.linkedTo(workspaceId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean link(long workspaceId, long connectionId, long organizationId) {
        return links.link(workspaceId, connectionId, organizationId) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void unlink(long workspaceId, long connectionId) {
        links.unlink(workspaceId, connectionId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Long> release(long workspaceId, @Nullable Long connectionId) {
        return links.release(workspaceId, connectionId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteBoundRows(long workspaceId) {
        links.release(workspaceId, null);
    }
}
