package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** What GitHub's settings add when Connection connects a workspace to an installation of the GitHub App. */
@Component
@RequiredArgsConstructor
public class InstallationConnector {
    private final StoredConnectionQuery connections;

    /**
     * The installation of this connection while it is active and belongs to the App {@code appId}. Another App does not
     * know the installation, and its 404 does not mean that the installation is gone.
     */
    @Transactional(readOnly = true)
    public Optional<Long> installationOfApp(long workspaceId, long connectionId, long appId) {
        return connections
                .findActive(new WorkspaceConnectionRef(IntegrationKind.GITHUB, workspaceId, null, connectionId))
                .map(StoredConnection::config)
                .flatMap(config -> config instanceof GitHubAppConfig app && Objects.equals(app.appId(), appId)
                        ? Optional.ofNullable(app.installationId())
                        : Optional.empty());
    }
}
