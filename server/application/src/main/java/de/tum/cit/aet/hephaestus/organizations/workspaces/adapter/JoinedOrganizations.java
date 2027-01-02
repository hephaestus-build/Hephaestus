package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectionPeople;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The organization links of all tools. The id of an organization is unique over all tools. */
@Component
@RequiredArgsConstructor
class JoinedOrganizations implements WorkspaceRoots.Organizations {
    private final List<WorkspaceRoots.ToolOrganizations> tools;
    private final ConnectionPeople connections;

    @Override
    public Map<Long, Long> linked(Map<Long, Long> connectionsByWorkspace) {
        var links = new HashMap<Long, Long>();
        tools.forEach(tool -> links.putAll(tool.linked(connectionsByWorkspace)));
        return links;
    }

    @Override
    public Map<Long, Long> ofRoleConnections(Collection<Long> workspaceIds) {
        return linked(connections.roleConnections(workspaceIds));
    }

    @Override
    public List<Long> linkedTo(long workspaceId) {
        return tools.stream()
                .flatMap(tool -> tool.linkedTo(workspaceId).stream())
                .sorted()
                .toList();
    }

    @Override
    public boolean link(long workspaceId, long connectionId, long organizationId) {
        return tools.stream().anyMatch(tool -> tool.link(workspaceId, connectionId, organizationId));
    }

    @Override
    public void unlink(long workspaceId, long connectionId) {
        tools.forEach(tool -> tool.unlink(workspaceId, connectionId));
    }

    @Override
    public List<Long> release(long workspaceId, @Nullable Long connectionId) {
        return tools.stream()
                .flatMap(tool -> tool.release(workspaceId, connectionId).stream())
                .sorted()
                .toList();
    }
}
