package de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.access.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.provider.ApiCredentialProvider;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class GitLabCredentialProvider implements ApiCredentialProvider {

    private static final Logger log = LoggerFactory.getLogger(GitLabCredentialProvider.class);

    private final ConnectionService connectionService;
    private final CredentialReader credentialReader;

    public GitLabCredentialProvider(ConnectionService connectionService, CredentialReader credentialReader) {
        this.connectionService = connectionService;
        this.credentialReader = credentialReader;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public Optional<CredentialBundle> resolve(WorkspaceConnectionRef ref) {
        if (ref == null || ref.kind() != IntegrationKind.GITLAB) {
            return Optional.empty();
        }
        Optional<Connection> connection = connectionService.findReferenced(ref);
        if (connection.isEmpty()) {
            log.debug("No GitLab Connection for workspace={}", ref.workspaceId());
            return Optional.empty();
        }
        Connection conn = connection.get();
        if (conn.getCredentialsEncrypted() == null) {
            log.warn(
                    "GitLab Connection {} has no credentials_encrypted blob; cannot resolve PAT",
                    ref.providerAccountId());
            return Optional.empty();
        }
        return credentialReader.credentialsOf(conn);
    }
}
