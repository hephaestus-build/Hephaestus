package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class SourceCredentialReader implements SourceCredentials {
    private final ConnectionRepository repository;
    private final CredentialReader credentials;
    private final WorkspaceSummaryQuery workspaces;

    @Override
    @Transactional(
            readOnly = true,
            noRollbackFor = {CredentialUnreadableException.class, MissingCredentialKeyException.class})
    public Optional<SourceAccess> withToken(long workspaceId) {
        return access(workspaceId, credentials::credentialsOf);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SourceAccess> withReadOnlyToken(long workspaceId) {
        return access(workspaceId, credentials::readWithoutRecording);
    }

    private Optional<SourceAccess> access(
            long workspaceId, Function<Connection, Optional<CredentialBundle>> readCredential) {
        return activeForRequests(workspaceId)
                .flatMap(connection -> SourceConnectionReader.toSource(connection)
                        .map(source -> new SourceAccess(
                                source,
                                source.authMode() == AuthMode.ACCESS_TOKEN
                                        ? readCredential
                                                .apply(connection)
                                                .flatMap(stored -> stored instanceof BearerToken bearer
                                                        ? Optional.of(bearer)
                                                        : Optional.empty())
                                                .orElse(null)
                                        : null)));
    }

    private Optional<Connection> activeForRequests(long workspaceId) {
        return SourceConnectionReader.onlyActive(repository.findByWorkspaceIdAndStateAndKindIn(
                        workspaceId, ConnectionState.ACTIVE, SourceConnectionReader.SOURCE_KINDS))
                .filter(connection -> SourceConnectionReader.mayAsk(workspaces, workspaceId));
    }
}
