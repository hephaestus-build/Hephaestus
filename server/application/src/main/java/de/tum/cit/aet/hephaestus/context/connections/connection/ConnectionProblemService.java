package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class ConnectionProblemService implements ConnectionProblemRecorder, ConnectionProblemQuery {
    private static final Set<ConnectionProblemType> DELIVERY_PROBLEMS =
            EnumSet.of(ConnectionProblemType.WEBHOOK_CONNECTION_ERROR, ConnectionProblemType.WEBHOOK_HTTP_ERROR);

    /** A provider that gives no answer for this time does not recover soon, so the admins hear about it. */
    private static final Duration LASTING = Duration.ofHours(1);

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    private final ConnectionRepository connections;
    private final ConnectionsOfOrganization organization;
    private final ConnectionService connectionService;
    private final ConnectionWebhooks webhooks;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final WorkspaceLocks workspaces;
    private final IntegrationCatalog tools;

    @Override
    @Transactional
    public void report(long connectionId, long workspaceId, ConnectionProblemType problem, boolean recovered) {
        recordChange(connectionId, workspaceId, problem, recovered);
    }

    /**
     * Reports what a check of the webhooks found. After a disconnect, a reconnect or a new credential since that check read
     * the connection, it reports nothing.
     */
    @Transactional
    public void observeWebhooks(
            ConnectionFencingToken fencingToken, long workspaceId, ConnectionProblemType problem, boolean recovered) {
        lockUnchanged(fencingToken, workspaceId)
                .ifPresent(connection -> recordChange(connection.getId(), workspaceId, problem, recovered));
    }

    /**
     * Reports that the provider refuses webhooks, or does not say whether they exist, with the same limit as
     * {@link #observeWebhooks}. The page shows it at once. The alert goes out once: at a refusal, or when the provider
     * gave no answer for {@link #LASTING}. When only the projects changed, no other alert goes out. A connection whose
     * credential is refused shows only that, also when the refusal answered a request of this check.
     *
     * @param projectIds the projects without a confirmed webhook, or none when the connection has none at all
     * @param refused whether the provider refused one of them. Otherwise it gave no answer, and the next try can work
     */
    @Transactional
    public void reportUnconfirmedWebhooks(
            ConnectionFencingToken fencingToken, long workspaceId, Set<Long> projectIds, boolean refused) {
        lockUnchanged(fencingToken, workspaceId)
                .filter(connection -> !connection.hasReported(ConnectionProblemType.CREDENTIAL_REFUSED))
                .ifPresent(connection -> {
                    Instant now = clock.instant();
                    boolean announced = connection.hasAnnounced(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
                    boolean announces = refused || lasts(connection, now);
                    var reported = connection.reportUnconfirmedWebhooks(projectIds, now, announces);
                    if (!announced && announces) {
                        publish(connection, ConnectionProblemType.WEBHOOK_UNAVAILABLE, false, reported.revision(), now);
                    }
                });
    }

    private static boolean lasts(Connection connection, Instant now) {
        var reported = connection.getProblems().get(ConnectionProblemType.WEBHOOK_UNAVAILABLE);
        return reported != null
                && reported.since() != null
                && !now.isBefore(reported.since().plus(LASTING));
    }

    /** The connection under its lock. It is empty after a disconnect, a reconnect or a new credential. */
    private Optional<Connection> lockUnchanged(ConnectionFencingToken fencingToken, long workspaceId) {
        connections.acquireLifecycleLock(fencingToken.connectionId(), workspaceId);
        return connections
                .findByIdAndWorkspaceId(fencingToken.connectionId(), workspaceId)
                .filter(connection -> isUnchanged(connection, fencingToken));
    }

    private static boolean isUnchanged(Connection connection, ConnectionFencingToken fencingToken) {
        return connection.getState() == ConnectionState.ACTIVE
                && connection.fencingToken().equals(fencingToken);
    }

    /** The webhooks deliver again. A new credential since the check changes nothing about that, but a reconnect does. */
    @Transactional
    public void reportRestoredAccess(ConnectionFencingToken token, long workspaceId) {
        connections.findAndLockLifecycleConnection(token.connectionId(), workspaceId);
        connections
                .findByIdAndWorkspaceId(token.connectionId(), workspaceId)
                .filter(row -> row.getState() == ConnectionState.ACTIVE
                        && row.getLifecycleGeneration() == token.lifecycleGeneration())
                .ifPresent(this::publishRestored);
    }

    /**
     * Call it after the check of the webhooks. Only a read that starts after that check also finds what a missing webhook
     * did not deliver, so a read since the replacement alone is not enough.
     */
    @Transactional
    public void reportRestoredAccess(ConnectionCredentialsReplacedEvent event) {
        connections.findAndLockLifecycleConnection(event.connectionId(), event.workspaceId());
        connections
                .findByIdAndWorkspaceId(event.connectionId(), event.workspaceId())
                .filter(row -> row.getState() == ConnectionState.ACTIVE)
                .filter(row -> row.getActivatedAt() == null
                        || event.replacedAt() == null
                        || !row.getActivatedAt().isAfter(event.replacedAt()))
                .ifPresent(this::publishRestored);
    }

    private void publishRestored(Connection connection) {
        events.publishEvent(connection.accessRestored(false, clock.instant()));
    }

    @Override
    @Transactional
    public void reportEnded(long connectionId, long workspaceId) {
        connections.acquireLifecycleLock(connectionId, workspaceId);
        connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .ifPresent(
                        connection -> change(connection, workspaceId, ConnectionProblemType.CREDENTIAL_REFUSED, false));
    }

    /**
     * Keeps what the provider says about its deliveries to {@code observed}, unless the connection holds other webhooks since
     * then.
     */
    @Transactional
    public void observeDeliveries(
            long connectionId,
            long workspaceId,
            WebhookSet observed,
            Set<ConnectionProblemType> failures,
            boolean everyHookAnswered) {
        connections.acquireLifecycleLock(connectionId, workspaceId);
        connections
                .findByIdAndWorkspaceId(connectionId, workspaceId)
                .filter(connection -> connection.getState() == ConnectionState.ACTIVE
                        && webhooks.find(workspaceId, connectionId).equals(observed))
                .ifPresent(connection -> {
                    boolean failed = DELIVERY_PROBLEMS.stream().anyMatch(connection::hasReported);
                    DELIVERY_PROBLEMS.stream()
                            // A webhook without an answer can be the one that failed, so it ends no problem.
                            .filter(type -> everyHookAnswered || failures.contains(type))
                            .forEach(type -> recordChange(connectionId, workspaceId, type, !failures.contains(type)));
                    if (failed && DELIVERY_PROBLEMS.stream().noneMatch(connection::hasReported)) {
                        publishRestored(connection);
                    }
                });
    }

    @Override
    @Transactional
    public void observeCredential(IntegrationKind kind, long workspaceId, String token, boolean refused) {
        connectionService.findActive(workspaceId, kind).ifPresent(connection -> {
            if (connection.hasReported(ConnectionProblemType.CREDENTIAL_REFUSED) == refused) return;
            connections.acquireLifecycleLock(connection.getId(), workspaceId);
            Objects.requireNonNull(entityManager).refresh(connection);
            if (connectionService
                    .findActiveBearerToken(workspaceId, kind)
                    .filter(current -> current.token().equals(token))
                    .isEmpty()) {
                return;
            }
            if (connection.hasReported(ConnectionProblemType.CREDENTIAL_REFUSED) == refused) return;
            change(connection, workspaceId, ConnectionProblemType.CREDENTIAL_REFUSED, !refused);
            if (!refused) publishRestored(connection);
        });
    }

    @Override
    @Transactional
    public void observeCredential(
            long workspaceId, ConnectionFencingToken fencingToken, Instant askedAt, boolean refused) {
        connections
                .findByIdAndWorkspaceId(fencingToken.connectionId(), workspaceId)
                .filter(connection -> isNews(connection, fencingToken, askedAt, refused))
                .ifPresent(connection -> {
                    connections.acquireLifecycleLock(connection.getId(), workspaceId);
                    Objects.requireNonNull(entityManager).refresh(connection);
                    if (isNews(connection, fencingToken, askedAt, refused)) {
                        change(connection, workspaceId, ConnectionProblemType.CREDENTIAL_REFUSED, !refused);
                        if (!refused) publishRestored(connection);
                    }
                });
    }

    @Override
    @Transactional
    public void observeInstallation(long appId, long installationId, boolean refused) {
        for (var key : connections.findActiveByInstallation(appId, installationId))
            organization.in(
                    key.workspaceId(),
                    () -> observeInstallation(key.id(), key.workspaceId(), appId, installationId, refused));
    }

    private boolean observeInstallation(
            long connectionId, long workspaceId, long appId, long installationId, boolean refused) {
        var connection =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElse(null);
        // Each new token asks, so a connection without news waits for no lock.
        if (connection == null || connection.hasReported(ConnectionProblemType.PROVIDER_REFUSED) == refused)
            return false;
        connections.acquireLifecycleLock(connectionId, workspaceId);
        Objects.requireNonNull(entityManager).refresh(connection);
        if (connection.getState() != ConnectionState.ACTIVE
                || !connection.getConfig().usesInstallation(appId, Long.toString(installationId))) return false;
        recordChange(connectionId, workspaceId, ConnectionProblemType.PROVIDER_REFUSED, !refused);
        return true;
    }

    private static boolean isNews(
            Connection connection, ConnectionFencingToken fencingToken, Instant askedAt, boolean refused) {
        if (!isUnchanged(connection, fencingToken)) return false;
        var refusal = connection.getProblems().get(ConnectionProblemType.CREDENTIAL_REFUSED);
        if (refused) return refusal == null;
        return refusal != null && (refusal.since() == null || !askedAt.isBefore(refusal.since()));
    }

    private void recordChange(long connectionId, long workspaceId, ConnectionProblemType problem, boolean recovered) {
        connections.acquireLifecycleLock(connectionId, workspaceId);
        connections.findByIdAndWorkspaceId(connectionId, workspaceId).ifPresent(connection -> {
            if (connection.hasReported(problem) != recovered) return;
            change(connection, workspaceId, problem, recovered);
            // The provider can have changed what it covers in the meantime, so the next read starts from the beginning.
            if (recovered
                    && problem == ConnectionProblemType.PROVIDER_SUSPENDED
                    && connection.getState() == ConnectionState.ACTIVE) {
                events.publishEvent(connection.accessRestored(true, clock.instant()));
            }
        });
    }

    private void change(Connection connection, long workspaceId, ConnectionProblemType problem, boolean recovered) {
        long connectionId = connection.getId();
        Instant now = clock.instant();
        // Nobody waits for the end of a problem that no event told about.
        boolean silent = recovered && !connection.hasAnnounced(problem);
        if (recovered) connection.endProblems(problem);
        else connection.reportProblem(problem, now);
        if (problem == ConnectionProblemType.CREDENTIAL_REFUSED) {
            if (recovered) {
                log.info(
                        "Integration credential accepted again: workspaceId={}, connectionId={}, kind={}",
                        workspaceId,
                        connectionId,
                        connection.getKind());
            } else {
                log.atWarn()
                        .addKeyValue("event.name", "integration.credential.refused")
                        .addKeyValue(
                                "integration.kind", connection.getKind().name().toLowerCase(Locale.ROOT))
                        .addKeyValue("workspace.id", workspaceId)
                        .log(
                                "Integration credential refused: workspaceId={}, connectionId={}, kind={}",
                                workspaceId,
                                connectionId,
                                connection.getKind());
            }
        }
        if (!silent) publish(connection, problem, recovered, connection.getProblemsRevision(), now);
    }

    private void publish(
            Connection connection, ConnectionProblemType problem, boolean recovered, long revision, Instant now) {
        events.publishEvent(new ConnectionProblemChangedEvent(
                connection.getId(),
                connection.getWorkspaceId(),
                connection.getKind(),
                problem,
                recovered,
                revision,
                now));
    }

    // This state change must join activation before notification fan-out registers its before-commit callback.
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onActivated(ConnectionLifecycleEvent.Activated event) {
        connections
                .findByIdAndWorkspaceId(event.connectionId(), event.workspaceId())
                // The activation itself says that the access works again.
                .ifPresent(connection -> List.copyOf(connection.getProblems().keySet())
                        .forEach(problem -> change(connection, event.workspaceId(), problem, true)));
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onCredentialsReplaced(ConnectionCredentialsReplacedEvent event) {
        recordChange(event.connectionId(), event.workspaceId(), ConnectionProblemType.CREDENTIAL_REFUSED, true);
        recordChange(event.connectionId(), event.workspaceId(), ConnectionProblemType.CREDENTIAL_SHARED, true);
        recordChange(event.connectionId(), event.workspaceId(), ConnectionProblemType.CREDENTIAL_EXPIRING, true);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<List<AnnouncedConnection>> holdAnnounced(long workspaceId) {
        if (!workspaces.holdActive(workspaceId)) return Optional.empty();
        var held = Set.copyOf(connections.shareForNotices(workspaceId));
        if (held.isEmpty()) return Optional.of(List.of());
        var rows = connections.findSummaryRows(workspaceId, tools.readableKinds());
        Instant now = clock.instant();
        var result = new ArrayList<AnnouncedConnection>();
        for (var row : rows) {
            if (!held.contains(row.id())) continue;
            // A notice outlives a single email. Reconnecting can keep the data only until erasure is due.
            if (row.state() == ConnectionState.DISCONNECTED
                    && (row.eraseAfter() == null || !row.eraseAfter().isAfter(now))) continue;
            var reports = ConnectionProblems.announced(row);
            if (row.state() == ConnectionState.ACTIVE || !reports.isEmpty()) {
                result.add(new AnnouncedConnection(row.id(), row.kind(), reports));
            }
        }
        return Optional.of(List.copyOf(result));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, Map<Report, String>> repairs(long workspaceId) {
        var rows = connections.findSummaryRows(workspaceId, tools.readableKinds());
        var active = new HashSet<IntegrationKind>();
        for (var row : rows) {
            if (row.state() == ConnectionState.ACTIVE) active.add(row.kind());
        }
        var result = new HashMap<Long, Map<Report, String>>();
        Instant now = clock.instant();
        for (var row : rows) {
            if (!tools.turnedOn(row.kind())) continue;
            boolean ended = row.state() == ConnectionState.DISCONNECTED;
            if (ended && (row.eraseAfter() == null || !row.eraseAfter().isAfter(now))) continue;
            var instructions = new HashMap<Report, String>();
            for (var report : ConnectionProblems.announced(row)) {
                if (!offersOperation(row.state(), report.type(), false, () -> active.contains(row.kind()))) continue;
                var repair = ended
                        ? report.action().repairAfterEnd(row.kind(), report.type())
                        : report.action().repair(row.kind(), report.type());
                if (repair != null) instructions.put(report.repairKey(), repair);
            }
            if (!instructions.isEmpty()) result.put(row.id(), Map.copyOf(instructions));
        }
        return Map.copyOf(result);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isCurrent(ConnectionProblemChangedEvent event) {
        return connections
                .findByIdAndWorkspaceId(event.connectionId(), event.workspaceId())
                .filter(connection -> {
                    var reported = connection.getProblems().get(event.problem());
                    // An end stores no revision, so the alerts about two ends in a row are both sent.
                    return event.recovered()
                            ? reported == null
                            : reported != null && reported.revision() == event.revision();
                })
                .filter(connection -> offersOperation(
                        connection.getState(),
                        event.problem(),
                        event.recovered(),
                        () -> connections.existsByWorkspaceIdAndKindAndState(
                                event.workspaceId(), connection.getKind(), ConnectionState.ACTIVE)))
                .isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ConnectionProblemAction> findAction(ConnectionProblemChangedEvent event) {
        return connections
                .findByIdAndWorkspaceId(event.connectionId(), event.workspaceId())
                .map(connection -> ConnectionProblems.action(
                        event.problem(), connection.getConfig().credentialUse()));
    }

    /** Delivery asks again, because a report can also arrive after its connection stopped. */
    private static boolean offersOperation(
            ConnectionState state,
            ConnectionProblemType cause,
            boolean recovered,
            BooleanSupplier hasActiveConnection) {
        return switch (state) {
            case ACTIVE -> true;
            // Slack reports a removed app after its connection ended. A connection to another team answers that alert.
            case DISCONNECTED ->
                cause == ConnectionProblemType.CREDENTIAL_REFUSED && !recovered && !hasActiveConnection.getAsBoolean();
        };
    }
}
