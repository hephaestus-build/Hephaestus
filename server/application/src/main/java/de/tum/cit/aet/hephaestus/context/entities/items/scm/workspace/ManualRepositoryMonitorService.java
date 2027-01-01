package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@WorkspaceAgnostic("Coordinates workspace repository mapping grants against their own provider authority")
public class ManualRepositoryMonitorService {
    private final List<ManualRepositoryMonitor> hosts;
    private final ActiveConnections sources;

    /** @param expectedNativeId the repository that must be at the path, or null for any */
    public RepositoryMonitor add(
            SyncedWorkspace workspace, long connectionId, String nameWithOwner, @Nullable Long expectedNativeId) {
        String slug = workspace.slug();

        Long workspaceId = workspace.id();
        ActiveConnection source = sources.findForRequests(workspaceId, connectionId)
                .orElseThrow(() -> new RepositoryProviderNotConnectedException(slug));
        var host = hosts.stream()
                .filter(candidate -> candidate.kind().equals(source.kind()))
                .findFirst()
                .orElseThrow(() -> new RepositoryProviderNotConnectedException(slug));
        return host.add(workspace, source, nameWithOwner, expectedNativeId);
    }
}
