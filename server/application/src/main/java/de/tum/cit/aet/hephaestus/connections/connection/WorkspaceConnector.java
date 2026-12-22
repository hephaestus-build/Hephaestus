package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectWorkspace;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Gives a workspace its source-control connection, in the transaction of the caller. */
@Component
@RequiredArgsConstructor
public class WorkspaceConnector implements ConnectWorkspace {
    private final ConnectionRepository connectionRepository;
    private final ConnectionLifecycle connectionLifecycle;
    private final StoreCredential credentials;

    @Override
    @Transactional
    public void withToken(
            long workspaceId,
            String instanceKey,
            ConnectionConfig config,
            String displayName,
            String token,
            String correlationId) {
        if (token.isBlank()) throw new IllegalArgumentException("A connection by token needs the token");
        var cause = new Cause(
                "PAT_PROVISIONED",
                "SYSTEM",
                "scm-connection-provisioner",
                correlationId,
                "Provisioned PAT connection on workspace creation");
        Connection fresh = new Connection(workspaceId, config.kind(), instanceKey, config);
        fresh.setDisplayName(displayName);
        Connection connection = connectionLifecycle.connectNew(connectionRepository.save(fresh), cause);
        credentials.store(connection, new BearerToken(token, null), cause);
    }
}
