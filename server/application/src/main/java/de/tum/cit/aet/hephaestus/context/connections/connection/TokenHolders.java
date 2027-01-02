package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection.StoredToken;
import java.util.List;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The two steps of {@link SharedTokens}, each in a transaction of its own. */
@Service
@RequiredArgsConstructor
public class TokenHolders {
    private final ConnectionRepository connections;
    private final ConnectionsOfOrganization organization;
    private final CredentialReader credentials;
    private final ConnectionProblemRecorder recorder;

    /** Leaves out a connection whose token cannot be named. */
    @Transactional(readOnly = true)
    public List<Holder> findActive(IntegrationKind kind) {
        return organization.collect(
                kind,
                workspace -> connections.findStoredTokens(workspace, kind.name()).stream()
                        .flatMap(stored -> Stream.ofNullable(holder(kind, stored)))
                        .toList());
    }

    @Transactional
    public void record(Holder holder, boolean shared) {
        organization.in(holder.workspaceId(), () -> store(holder, shared));
    }

    private boolean store(Holder holder, boolean shared) {
        long connectionId = holder.fencingToken().connectionId();
        connections.acquireLifecycleLock(connectionId, holder.workspaceId());
        connections
                .findByIdAndWorkspaceId(connectionId, holder.workspaceId())
                // The change that this comparison did not see starts the next one.
                .filter(connection -> connection.getState() == ConnectionState.ACTIVE
                        && connection.fencingToken().equals(holder.fencingToken()))
                .ifPresent(connection -> {
                    // The index must never see a shared token without its report, also between two flushes.
                    if (shared) report(connection, false);
                    connection.recordTokenDigest(holder.token().digest());
                    if (!shared) report(connection, true);
                });
        return shared;
    }

    private void report(Connection connection, boolean recovered) {
        recorder.report(
                connection.getId(), connection.getWorkspaceId(), ConnectionProblemType.CREDENTIAL_SHARED, recovered);
    }

    private @Nullable Holder holder(IntegrationKind kind, StoredToken stored) {
        String digest = credentials.tokenDigest(kind, stored);
        if (digest == null) return null;
        return new Holder(
                new ConnectionFencingToken(
                        stored.getId(), kind, stored.getLifecycleGeneration(), stored.getCredentialsGeneration()),
                stored.getWorkspaceId(),
                new Token(stored.getOrigin(), digest),
                digest.equals(stored.getTokenDigest()),
                stored.getReportedAsShared());
    }

    record Token(String origin, String digest) {}

    /**
     * @param recorded whether the connection stores the digest of its present token
     * @param reported whether it says now that it shares the token
     */
    record Holder(
            ConnectionFencingToken fencingToken, long workspaceId, Token token, boolean recorded, boolean reported) {}
}
