package de.tum.cit.aet.hephaestus.connections.outline.credentials;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineCredentialProvider implements ApiCredentialProvider {

    private static final Logger log = LoggerFactory.getLogger(OutlineCredentialProvider.class);

    private final ConnectionService connectionService;
    private final CredentialReader credentialReader;

    public OutlineCredentialProvider(ConnectionService connectionService, CredentialReader credentialReader) {
        this.connectionService = connectionService;
        this.credentialReader = credentialReader;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public Optional<CredentialBundle> resolve(IntegrationRef ref) {
        Optional<Connection> connection = connectionService.findReferenced(ref);
        if (connection.isEmpty()) {
            log.debug("Outline credential resolve: no Connection for workspace={}", ref.workspaceId());
            return Optional.empty();
        }
        Connection conn = connection.get();
        if (conn.getCredentialsEncrypted() == null) {
            log.warn("Outline Connection {} has no credentials blob — cannot resolve API token", conn.getId());
            return Optional.empty();
        }
        return credentialReader.credentialsOf(conn);
    }
}
