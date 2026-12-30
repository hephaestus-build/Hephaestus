package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;

/** The tools that are connected to a workspace, as each member may know them: no setting and no account. */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
@Tag(name = "Connections")
public class ConnectedToolsController {
    private final ActiveConnections.ConnectionStatus connections;
    private final List<ConnectableTool> providers;

    public record ConnectedToolDTO(
            @NonNull String connection, @NonNull String provider) {}

    @GetMapping("/connected-tools")
    public List<ConnectedToolDTO> listConnectedTools(WorkspaceContext workspace) {
        return providers.stream()
                .filter(ConnectableTool::turnedOn)
                .map(ConnectableTool::kind)
                .sorted()
                .flatMap(kind -> connections.findActiveId(workspace.id(), kind).stream()
                        .map(id -> new ConnectedToolDTO(id.toString(), kind.path())))
                .toList();
    }
}
