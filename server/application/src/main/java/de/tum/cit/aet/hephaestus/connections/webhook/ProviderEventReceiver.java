package de.tum.cit.aet.hephaestus.connections.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.consumer.ConsumerSubjectMath;
import de.tum.cit.aet.hephaestus.connections.consumer.EventTraceContext;
import de.tum.cit.aet.hephaestus.connections.consumer.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.handler.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.spi.ProviderEventSubscriptions;
import de.tum.cit.aet.hephaestus.connections.spi.VerifiedWebhookHandoff;
import de.tum.cit.aet.hephaestus.platform.metrics.IntegrationCoreMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Stores a verified delivery in the provider event inbox: one event for each workspace whose subscription matches its
 * subject, and one installation event when its subject is installation-wide. The subscribers are read in the
 * transaction that stores the events, so a workspace receives each delivery that arrives after its subscription
 * commits, and none is lost between the two.
 */
@Component
@ConditionalOnServerRole
public class ProviderEventReceiver {

    private static final Logger log = LoggerFactory.getLogger(ProviderEventReceiver.class);

    /** How long the receive path may take to store a delivery. */
    static final Duration DEADLINE = Duration.ofSeconds(2);

    /** The bound of each statement of the receive transaction; a blocked one fails before the deadline. */
    private static final Duration STATEMENT_TIMEOUT = Duration.ofMillis(1500);

    private final ProviderEventStore store;
    private final ProviderEventSubscriptions subscriptions;
    private final ConnectionRepository connections;
    private final MeterRegistry meters;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    private final EventTraceContext traceContext;
    private final TransactionTemplate transactions;
    private final Map<IntegrationKind, VerifiedWebhookHandoff> handoffs = new EnumMap<>(IntegrationKind.class);
    private final ExecutorService stores = Executors.newVirtualThreadPerTaskExecutor();

    public ProviderEventReceiver(
            ProviderEventStore store,
            ProviderEventSubscriptions subscriptions,
            ConnectionRepository connections,
            MeterRegistry meters,
            EventTraceContext traceContext,
            TransactionTemplate transactions,
            List<VerifiedWebhookHandoff> handoffs) {
        this.store = store;
        this.subscriptions = subscriptions;
        this.connections = connections;
        this.meters = meters;
        this.traceContext = traceContext;
        this.transactions = transactions;
        for (var handoff : handoffs) {
            if (this.handoffs.putIfAbsent(handoff.kind(), handoff) != null) {
                throw new IllegalArgumentException("Duplicate verified webhook handoff for " + handoff.kind());
            }
        }
    }

    /**
     * Stores the delivery within {@link #DEADLINE}, or fails it. The receiver then answers 503 inside every provider's
     * response window, Slack's 3 seconds the shortest, instead of waiting for the pool or a blocked statement. A store
     * that commits after its deadline is harmless: the provider's retry or redelivery finds the row and adds none.
     *
     * @return the number of events stored; 0 when no workspace receives the delivery or it was stored before
     * @throws QueryTimeoutException when the inbox did not store the delivery within the deadline
     */
    public int receive(
            IntegrationKind kind, String subject, String deliveryKey, Map<String, String> headers, byte[] body) {
        Map<String, String> stored = new LinkedHashMap<>(headers);
        traceContext.inject(stored);
        Future<Integer> pending = stores.submit(() -> store(kind, subject, deliveryKey, stored, body));
        try {
            return pending.get(DEADLINE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException late) {
            pending.cancel(true);
            throw new QueryTimeoutException("The inbox did not store the delivery within " + DEADLINE, late);
        } catch (InterruptedException interrupted) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new QueryTimeoutException("The receiver stopped while the inbox stored the delivery", interrupted);
        } catch (ExecutionException failed) {
            throw unwrap(failed);
        }
    }

    /** The store's own failure, so the pipeline maps a database failure to its 503 as before. */
    @SuppressWarnings("PMD.PreserveStackTrace") // The wrapper only carries the store thread's failure across.
    private static RuntimeException unwrap(ExecutionException failed) {
        Throwable cause = failed.getCause();
        if (cause instanceof RuntimeException runtime) return runtime;
        if (cause instanceof Error error) throw error;
        return new IllegalStateException(failed);
    }

    private int store(
            IntegrationKind kind, String subject, String deliveryKey, Map<String, String> stored, byte[] body) {
        String provider = kind.name().toLowerCase(Locale.ROOT);
        Integer count = transactions.execute(status -> {
            store.boundStatements(STATEMENT_TIMEOUT);
            List<ProviderEventStore.Arrival> arrivals = new ArrayList<>();
            boolean installation =
                    kind == IntegrationKind.GITHUB && ConsumerSubjectMath.isInstallationControlSubject(subject);
            String installationId =
                    kind == IntegrationKind.GITHUB ? stored.get(ProviderEvent.GITHUB_INSTALLATION_ID) : null;
            if (kind == IntegrationKind.GITHUB && !installation && installationId == null) {
                rejected(provider, "work-event-without-source");
                return 0;
            }
            if (installation) {
                var installationHeaders = new LinkedHashMap<>(stored);
                installationHeaders.put(ProviderEvent.SOURCE_SERVER_URL, PersonSourceNamespace.GITHUB_DEFAULT_URL);
                arrivals.add(new ProviderEventStore.Arrival(
                        null, provider, subject, deliveryKey, installationHeaders, body));
            } else if (kind == IntegrationKind.GITHUB
                    && ConsumerSubjectMath.matchesFilter(
                            ConsumerSubjectMath.installationAwareSubjectFilter(kind), subject)) {
                rejected(provider, "work-event-without-source");
                return 0;
            }
            var candidates = installation
                    ? List.<ProviderEventSubscriptions.Subscription>of()
                    : subscriptions.subscribers(subject);
            if (candidates.isEmpty() && arrivals.isEmpty()) {
                rejected(provider, "no-subscription");
            }
            // An App delivery can fan out to PAT workspaces that monitor the same repository. Its source
            // installation must still be active, even when its own workspace does not monitor this repository.
            var sources = !installation && installationId != null
                    ? connections.findAllByKindAndInstanceKeyAndStateIn(
                            kind, installationId, Arrays.asList(IntegrationState.values()))
                    : List.<Connection>of();
            var locked = new TreeMap<Long, Connection>();
            var configurations = new LinkedHashMap<Long, ConnectionConfig>();
            for (var source : sources) {
                locked.put(Objects.requireNonNull(source.getId()), source);
            }
            for (var candidate : candidates) {
                connections
                        .findByIdAndWorkspaceId(candidate.connectionId(), candidate.workspaceId())
                        .ifPresent(connection -> {
                            locked.put(candidate.connectionId(), connection);
                            configurations.put(candidate.connectionId(), connection.getConfig());
                        });
            }
            // All fan-out and source locks use the same global order, including cross-workspace deliveries.
            for (var remaining = locked.entrySet().iterator(); remaining.hasNext(); ) {
                var entry = remaining.next();
                Connection connection = entry.getValue();
                if (connections
                        .findAndLockLifecycleConnection(
                                entry.getKey(), connection.getWorkspace().getId())
                        .isEmpty()) {
                    remaining.remove();
                    continue;
                }
                // Selection may have loaded this entity before a concurrent suspension committed.
                Objects.requireNonNull(entityManager).refresh(connection);
            }
            if (!installation
                    && installationId != null
                    && sources.stream()
                            .filter(source -> locked.containsKey(Objects.requireNonNull(source.getId())))
                            .noneMatch(source -> source.getState() == IntegrationState.ACTIVE
                                    && source.getConfig() instanceof ConnectionConfig.GitHubAppConfig config
                                    && config.installationId() != null
                                    && installationId.equals(
                                            config.installationId().toString()))) {
                rejected(provider, "connection-not-active");
                return 0;
            }
            var handoff = handoffs.get(kind);
            int handled = 0;
            for (var candidate : candidates) {
                long workspaceId = candidate.workspaceId();
                Connection connection = locked.get(candidate.connectionId());
                if (connection == null) {
                    rejected(provider, "connection-missing");
                    continue;
                }
                ConnectionConfig configured = Objects.requireNonNull(configurations.get(candidate.connectionId()));
                if (connection.getKind() != kind || !admits(connection.getState(), subject)) {
                    rejected(provider, "connection-not-active");
                    continue;
                }
                if (!configured.equals(connection.getConfig())) {
                    // Retry selection on the current route instead of attributing an old event to a new config.
                    throw new TransientDataAccessResourceException("Connection changed during webhook admission");
                }
                if (!matchesVerifiedRoute(kind, connection, workspaceId, stored)) {
                    rejected(provider, "connection-route-mismatch");
                    continue;
                }
                String source = kind == IntegrationKind.GITHUB
                        ? PersonSourceNamespace.GITHUB_DEFAULT_URL
                        : configured
                                .sourceNamespace(kind)
                                .orElseThrow(() ->
                                        new IllegalStateException("An active connection requires its source namespace"))
                                .serverUrl();
                var workspaceHeaders = new LinkedHashMap<>(stored);
                workspaceHeaders.put(ProviderEvent.SOURCE_SERVER_URL, source);
                var arrival = new ProviderEventStore.Arrival(
                        workspaceId, provider, subject, deliveryKey, workspaceHeaders, body);
                if (handoff == null) arrivals.add(arrival);
                else {
                    long id = candidate.connectionId();
                    handled += handoff.store(
                            new VerifiedWebhookHandoff.LockedBinding(id, connection.getInstanceKey(), configured),
                            arrival);
                }
            }
            return handled + store.store(arrivals);
        });
        return count == null ? 0 : count;
    }

    /** A suspended connection still holds its data, so it takes the notice that ends it, and nothing else. */
    private static boolean admits(IntegrationState state, String subject) {
        return state == IntegrationState.ACTIVE
                || (state == IntegrationState.SUSPENDED && ConsumerSubjectMath.isRemovalNotice(subject));
    }

    private void rejected(String provider, String reason) {
        log.info("Webhook admission refused: provider={}, reason={}", provider, reason);
        meters.counter(IntegrationCoreMetrics.WEBHOOK_REJECTED, "provider", provider, "reason", reason)
                .increment();
    }

    /** Route metadata comes from signature verification, never from a request's passthrough headers. */
    private static boolean matchesVerifiedRoute(
            IntegrationKind kind, Connection connection, long workspaceId, Map<String, String> headers) {
        return switch (kind) {
            case GITHUB ->
                connection
                                .getConfig()
                                .sourceOrigin(kind)
                                .filter(PersonSourceNamespace.GITHUB_DEFAULT_URL::equals)
                                .isPresent()
                        && switch (connection.getConfig()) {
                            case ConnectionConfig.GitHubAppConfig config ->
                                config.installationId() != null
                                        && config.installationId()
                                                .toString()
                                                .equals(headers.get(ProviderEvent.GITHUB_INSTALLATION_ID));
                            case ConnectionConfig.GitHubPatConfig ignored -> true;
                            default -> false;
                        };
            case SLACK -> true;
            case FIGMA -> false;
            case GITLAB ->
                connection.getConfig() instanceof ConnectionConfig.GitLabConfig config
                        && Long.toString(workspaceId).equals(headers.get(ProviderEvent.ROUTE_WORKSPACE))
                        && ScmOrigin.of(config.serverUrl())
                                .map(origin -> origin.equals(headers.get(ProviderEvent.ROUTE_ORIGIN)))
                                .orElse(false)
                        && config.gitlabGroupId().toString().equals(headers.get(ProviderEvent.ROUTE_GROUP_ID));
            case OUTLINE ->
                connection.getConfig() instanceof ConnectionConfig.OutlineConfig config
                        && config.webhookRoute() != null
                        && config.webhookRoute().equals(headers.get(ProviderEvent.OUTLINE_ROUTE));
        };
    }

    @PreDestroy
    void close() {
        stores.shutdownNow();
    }
}
