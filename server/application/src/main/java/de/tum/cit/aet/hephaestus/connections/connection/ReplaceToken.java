package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionCredentialsReplacedEvent;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepairs;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Stores a new token on the workspace's active connection, from a person or from a renewal at the provider. */
@Component
@RequiredArgsConstructor
public class ReplaceToken {
    private final ConnectionRepository connectionRepository;
    private final ProviderResourceRepairs resourceRepairs;
    private final CredentialBundleConverter credentialConverter;
    private final ApplicationEventPublisher eventPublisher;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    /**
     * Replace the credential blob on the workspace's ACTIVE Connection. Empty when no ACTIVE row
     * exists. A GitHub App connection runs on its installation, not on a stored token, so it refuses
     * one here, inside the write, rather than in a caller's earlier look at a row that may since have
     * changed mode. A non-null {@code expected} names the connection, and admits a provider answer only for the
     * credential and lifecycle that authorized its request.
     */
    @Transactional
    public Optional<BearerTokenReplacement> replace(
            long workspaceId, IntegrationKind kind, BearerToken bundle, @Nullable ConnectionGrant expected) {
        Optional<Connection> target = expected == null
                ? connectionRepository.findActive(workspaceId, kind)
                : connectionRepository.findByIdAndWorkspaceId(expected.connectionId(), workspaceId);
        return target.flatMap(c -> {
            if (c.getConfig() instanceof ConnectionConfig.GitHubAppConfig) {
                throw new ConnectionModeConflictException("The GitHub connection of workspace "
                        + workspaceId
                        + " is an App installation. It uses no stored token, so there is nothing to replace.");
            }
            resourceRepairs.requireAdoptableChange(c, c.getConfig(), bundle);
            connectionRepository.acquireLifecycleLock(c.getId(), workspaceId);
            Objects.requireNonNull(entityManager).refresh(c);
            if (c.getState() != IntegrationState.ACTIVE
                    || c.getConfig() instanceof ConnectionConfig.GitHubAppConfig
                    || (expected != null && !expected.equals(c.grant()))) {
                return Optional.empty();
            }
            boolean replacedExisting = c.hasCredentials();
            c.setCredentials(bundle, credentialConverter);
            if (c.getConfig() instanceof ConnectionConfig.GitLabConfig cfg) {
                c.setConfig(cfg.withTokenMetadata(null));
            }
            // A manual save has no provider response. Retire the previous warning before the listener can
            // announce that the provider accepted the new token.
            if (expected == null) c.supersedeCredentialProblem();
            eventPublisher.publishEvent(new ConnectionCredentialsReplacedEvent(c.getId(), workspaceId, kind));
            return Optional.of(new BearerTokenReplacement(connectionRepository.save(c), replacedExisting));
        });
    }
}
