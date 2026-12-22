package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionResourcesChangedEvent;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabProjectExclusions;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Keeps the stops in the connection's configuration, beside the settings that other writers change. */
@Component
@RequiredArgsConstructor
class StoredGitLabProjectStops implements GitLabProjectStops {
    private final ConnectionRepository connections;
    private final ApplicationEventPublisher events;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Override
    @Transactional(readOnly = true)
    public Optional<StoppedProjects> find(long workspaceId) {
        return connections.findSourceConnections(workspaceId, null, List.of(IntegrationKind.GITLAB)).stream()
                .flatMap(row -> row.config() instanceof GitLabConfig config
                        ? Stream.of(new StoppedProjects(
                                new ConnectionGrant(
                                        row.id(),
                                        IntegrationKind.GITLAB,
                                        row.lifecycleGeneration(),
                                        row.credentialsGeneration()),
                                config.serverUrl(),
                                config.projectExclusions().nativeIds().stream()
                                        .map(id -> new Stop(
                                                id,
                                                config.projectExclusions()
                                                        .stopReceipt(id)
                                                        .orElse(null)))
                                        .toList()))
                        : Stream.empty())
                .findFirst();
    }

    @Override
    @Transactional
    public boolean stop(long workspaceId, long nativeId, @Nullable UUID receipt) {
        return change(
                workspaceId,
                exclusions ->
                        receipt == null ? exclusions.stopWithoutReceipt(nativeId) : exclusions.stop(nativeId, receipt));
    }

    @Override
    @Transactional
    public boolean include(long workspaceId, long nativeId) {
        return change(workspaceId, exclusions -> exclusions.include(nativeId));
    }

    private boolean change(long workspaceId, UnaryOperator<GitLabProjectExclusions> change) {
        Connection connection =
                connections.findActive(workspaceId, IntegrationKind.GITLAB).orElse(null);
        if (connection == null) return false;
        connections.acquireLifecycleLock(connection.getId(), workspaceId);
        // The stops of a change that committed during the wait are kept.
        Objects.requireNonNull(entityManager).refresh(connection);
        if (connection.getState() != IntegrationState.ACTIVE
                || !(connection.getConfig() instanceof GitLabConfig config)) return false;
        connection.setConfig(config.withProjectExclusions(change.apply(config.projectExclusions())));
        connections.save(connection);
        events.publishEvent(new ConnectionResourcesChangedEvent(workspaceId, connection.getId(), connection.getKind()));
        return true;
    }
}
