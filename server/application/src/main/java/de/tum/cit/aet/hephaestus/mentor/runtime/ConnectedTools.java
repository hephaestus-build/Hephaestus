package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;

/** The tools that are connected to a workspace, for the Mentor's page. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConnectedTools {
    private final ActiveConnections.ConnectionStatus connections;
    private final List<ConnectableTool> providers;

    public record ConnectedToolDTO(
            @NonNull String connection, @NonNull String provider) {}

    List<ConnectedToolDTO> of(long workspace) {
        return providers.stream()
                .filter(ConnectableTool::turnedOn)
                .map(ConnectableTool::kind)
                .sorted()
                .flatMap(kind -> connections.findActiveId(workspace, kind).stream()
                        .map(id -> new ConnectedToolDTO(id.toString(), kind.path())))
                .toList();
    }
}
