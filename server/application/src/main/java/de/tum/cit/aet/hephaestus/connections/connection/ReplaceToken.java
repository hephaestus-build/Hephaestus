package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepairs;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Stores a new token that the provider accepted, from a person or from a renewal at the provider. */
@Component
@RequiredArgsConstructor
public class ReplaceToken {
    private final ConnectionRepository connectionRepository;
    private final ProviderResourceRepairs resourceRepairs;
    private final StoreCredential credentials;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    /**
     * Replaces the token of the connection that {@code expected} names. The provider answered for that connection as it
     * was before the request, so the answer is empty when the connection ended or its token changed since then. A connection
     * that runs on its installation, not on a stored token, refuses one here, inside the write, rather than in a caller's earlier look at a row that may since have changed mode. {@code cause} is the entry in the
     * history of the connection.
     */
    @Transactional
    public Optional<BearerTokenReplacement> replace(
            long workspaceId, IntegrationKind kind, BearerToken bundle, ConnectionGrant expected, Cause cause) {
        return connectionRepository
                .findByIdAndWorkspaceId(expected.connectionId(), workspaceId)
                .flatMap(c -> {
                    if (!c.getConfig().credentialUse().carriesRequests()) {
                        throw new ConnectionModeConflictException("The connection "
                                + c.getId()
                                + " of workspace "
                                + workspaceId
                                + " uses no stored token, so there is nothing to replace.");
                    }
                    resourceRepairs.requireAdoptableChange(c, c.getConfig(), bundle);
                    connectionRepository.acquireLifecycleLock(c.getId(), workspaceId);
                    Objects.requireNonNull(entityManager).refresh(c);
                    if (c.getState() != IntegrationState.ACTIVE
                            || !c.getConfig().credentialUse().carriesRequests()
                            || !expected.equals(c.grant())) {
                        return Optional.empty();
                    }
                    boolean replacedExisting = c.hasCredentials();
                    return Optional.of(
                            new BearerTokenReplacement(credentials.store(c, bundle, cause), replacedExisting));
                });
    }
}
