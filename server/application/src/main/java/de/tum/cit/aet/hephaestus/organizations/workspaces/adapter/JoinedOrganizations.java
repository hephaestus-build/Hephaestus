package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectionPeople;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The organization links of all tools. The id of an organization is unique over all tools. */
@Component
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class JoinedOrganizations implements WorkspaceRoots.Organizations {
    private final List<WorkspaceRoots.ToolOrganizations> tools;
    private final ConnectionPeople connections;
    private final ActorPlaces places;

    /** Each link is open only to its own workspace, so this binds them in turn. */
    @Override
    @Transactional(readOnly = true)
    public Map<Long, Long> linked(Map<Long, Long> connectionsByWorkspace) {
        return linkedOf(connectionsByWorkspace);
    }

    private Map<Long, Long> linkedOf(Map<Long, Long> connectionsByWorkspace) {
        var links = new HashMap<Long, Long>();
        places.inOwnWorkspaces(connectionsByWorkspace.keySet(), workspace -> {
            long connection = Objects.requireNonNull(connectionsByWorkspace.get(workspace));
            tools.forEach(tool -> links.putAll(tool.linked(Map.of(workspace, connection))));
        });
        return links;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, Long> ofRoleConnections(Collection<Long> workspaceIds) {
        return linkedOf(connections.roleConnections(workspaceIds));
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
