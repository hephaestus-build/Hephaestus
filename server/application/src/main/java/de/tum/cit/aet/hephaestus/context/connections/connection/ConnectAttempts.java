package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Notes what the workspace has when a person starts a connect, and says later whether that still holds. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConnectAttempts {
    private final ConnectionRepository connections;

    /**
     * The caller holds the workspace. A first connection gets its row when the provider has confirmed, so an attempt that
     * nobody finishes leaves none.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ConnectAttempt start(long workspaceId, IntegrationKind kind, Instant issuedAt, long actorAccountId) {
        var sameKind = ofKind(workspaceId, kind);
        // A source control redirect identifies the installation only after the person chooses it.
        if (selectsInstallation(kind)) {
            return new ConnectAttempt(workspaceId, kind, issuedAt, actorAccountId, null, generations(sameKind));
        }
        var active = sameKind.stream()
                .filter(connection -> connection.getState() == ConnectionState.ACTIVE)
                .toList();
        if (active.size() > 1) throw superseded();
        return ConnectionRepository.unique(active)
                .map(row -> new ConnectAttempt(
                        workspaceId, kind, issuedAt, actorAccountId, row.getId(), row.getLifecycleGeneration()))
                .orElseGet(() ->
                        new ConnectAttempt(workspaceId, kind, issuedAt, actorAccountId, null, generations(sameKind)));
    }

    /** The connection that the person reconnects, or null for a first connection. Both only while the attempt counts. */
    @Nullable
    Connection reconnected(ConnectAttempt attempt) {
        if (attempt.connectionId() == null) {
            var sameKind = ofKind(attempt.workspaceId(), attempt.kind());
            // Which instance the person chose is not known yet. An active one can be the same.
            if (selectsInstallation(attempt.kind())
                    || sameKind.stream().noneMatch(connection -> connection.getState() == ConnectionState.ACTIVE))
                requireUnchanged(attempt, sameKind);
            return null;
        }
        Connection owner = connections
                .findByIdAndWorkspaceId(attempt.connectionId(), attempt.workspaceId())
                .orElseThrow(ConnectAttempts::superseded);
        if (!owner.getKind().equals(attempt.kind())
                || owner.getLifecycleGeneration() != attempt.lifecycleGeneration()) {
            throw superseded();
        }
        return owner;
    }

    List<Connection> ofKind(long workspaceId, IntegrationKind kind) {
        return connections.findByWorkspaceIdAndKind(workspaceId, kind);
    }

    static void requireUnchanged(ConnectAttempt attempt, List<Connection> sameKind) {
        if (generations(sameKind) != attempt.lifecycleGeneration()) throw superseded();
    }

    static boolean selectsInstallation(IntegrationKind kind) {
        var provider = kind.providerType();
        return provider != null && provider.installationOrigin().isPresent();
    }

    private static long generations(List<Connection> sameKind) {
        // An installation webhook can add the chosen installation before the callback arrives.
        // Its first activation is harmless. Every subsequent change must invalidate the old state.
        return sameKind.stream()
                .filter(row -> row.getLifecycleGeneration() != 1
                        || row.getState() != ConnectionState.ACTIVE
                        || !selectsInstallation(row.getKind()))
                .mapToLong(Connection::getLifecycleGeneration)
                .sum();
    }

    private static IllegalStateException superseded() {
        return new IllegalStateException("This connection request was superseded. Start a new connection.");
    }
}
