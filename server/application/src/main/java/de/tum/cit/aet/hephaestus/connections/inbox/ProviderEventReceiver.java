package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLookup;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLookup.Recipients;
import de.tum.cit.aet.hephaestus.connections.contract.EventAdmission;
import de.tum.cit.aet.hephaestus.connections.inbox.InboxArrivals.Arrival;
import de.tum.cit.aet.hephaestus.connections.integrations.VerifiedEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationWork;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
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
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Stores a verified delivery in the provider event inbox: one event for each workspace whose connection receives it, and
 * one without a workspace when the delivery is about an installation. {@link ConnectionLookup} answers in the
 * transaction that stores the events, so a workspace receives each delivery that arrives after its connection commits,
 * and none is lost between the two.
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
    private final InboxArrivals inboxArrivals;
    private final ProviderEventHandlerResolver resolver;
    private final ConnectionLookup connections;
    private final List<InstallationOwner> installations;

    public interface InstallationOwner {
        IntegrationKind kind();

        Optional<OrganizationContext> find(String installationId);
    }

    private final MeterRegistry meters;

    private final EventTraceContext traceContext;
    private final TransactionTemplate transactions;
    /** By the event, for an admission that handles one alone, and otherwise by the provider. */
    private final Map<Object, EventAdmission> admissions = new HashMap<>();

    private final ExecutorService stores = Executors.newVirtualThreadPerTaskExecutor();

    public ProviderEventReceiver(
            ProviderEventStore store,
            InboxArrivals inboxArrivals,
            ProviderEventHandlerResolver resolver,
            ConnectionLookup connections,
            MeterRegistry meters,
            EventTraceContext traceContext,
            TransactionTemplate transactions,
            List<EventAdmission> admissions,
            List<InstallationOwner> installations) {
        this.installations = List.copyOf(installations);
        this.store = store;
        this.inboxArrivals = inboxArrivals;
        this.resolver = resolver;
        this.connections = connections;
        this.meters = meters;
        this.traceContext = traceContext;
        this.transactions = transactions;
        for (var admission : admissions) {
            var kind = IntegrationKind.fromName(admission.tool().toUpperCase(Locale.ROOT));
            String only = admission.onlyEvent();
            Object decidesAbout = only == null ? kind : new EventTypeKey(kind, only);
            if (this.admissions.putIfAbsent(decidesAbout, admission) != null) {
                throw new IllegalArgumentException("Two event admissions for " + decidesAbout);
            }
        }
    }

    /** Whether the inbox can tell the events of the provider apart: its adapter has a {@link SubjectParser}. */
    public boolean supports(IntegrationKind kind) {
        return resolver.supports(kind);
    }

    /** What became of a delivery that the inbox took. */
    public sealed interface Reception {
        /** @param events how many it added; 0 when no workspace receives the delivery or it was stored before */
        record Stored(int events) implements Reception {}

        /**
         * Nothing reads this event, so nothing of it is kept.
         *
         * @param eventType the event as a metric names it, never a text of the sender
         */
        record Unread(String eventType) implements Reception {}
    }

    /**
     * Stores the delivery within {@link #DEADLINE}, or fails it. The receiver then answers 503 inside every provider's
     * response window, Slack's 3 seconds the shortest, instead of waiting for the pool or a blocked statement. A store
     * that commits after its deadline is harmless: the provider's retry or redelivery finds the row and adds none.
     *
     * @throws QueryTimeoutException when the inbox did not store the delivery within the deadline
     */
    public Reception receive(IntegrationKind kind, VerifiedEvent event, String deliveryKey, byte[] body) {
        if (resolver.dispatch(event.subject()).isEmpty() && !handlesOnArrival(event.subject())) {
            return new Reception.Unread(resolver.unhandledEventLabel(kind, event.subject()));
        }
        Map<String, String> stored = new LinkedHashMap<>();
        traceContext.inject(stored);
        var organization = OrganizationContext.current();
        Future<Integer> pending = stores.submit(() -> {
            var owner = organization;
            if (event.sender() instanceof VerifiedEvent.Installation installation) {
                owner = InstallationWork.bind()
                        .call(() -> installations.stream()
                                .filter(lookup -> lookup.kind().equals(kind))
                                .findFirst()
                                .orElseThrow()
                                .find(installation.id()));
                if (owner.isEmpty()) {
                    if (installation.work() != null) {
                        rejected(kind.path(), "unknown-installation");
                        return 0;
                    }
                    return InstallationWork.bind().call(() -> store(kind, event, deliveryKey, stored, body));
                }
            }
            return owner.orElseThrow().bind().call(() -> store(kind, event, deliveryKey, stored, body));
        });
        try {
            return new Reception.Stored(pending.get(DEADLINE.toMillis(), TimeUnit.MILLISECONDS));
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
            IntegrationKind kind, VerifiedEvent event, String deliveryKey, Map<String, String> stored, byte[] body) {
        String provider = kind.path();
        Integer count = transactions.execute(status -> {
            store.boundStatements(STATEMENT_TIMEOUT);
            return switch (connections.recipients(kind, event)) {
                case Recipients.Installation(String serverUrl) ->
                    store.store(
                            List.of(arrival(null, null, kind, event, deliveryKey, serverUrl, null, 0, stored, body)));
                case Recipients.Connections(var active, var refusals) -> {
                    refusals.forEach(reason -> rejected(provider, reason));
                    List<Arrival> arrivals = new ArrayList<>();
                    var admission = admission(kind, event.subject());
                    int received = 0;
                    for (var connection : active) {
                        var arrival = arrival(
                                connection.workspaceId(),
                                connection.id(),
                                kind,
                                event,
                                deliveryKey,
                                connection.serverUrl(),
                                connection.serverId(),
                                connection.lifecycleGeneration(),
                                stored,
                                body);
                        if (admission == null) arrivals.add(arrival);
                        else if (inboxArrivals.receive(arrival, admission)) received++;
                    }
                    yield received + store.store(arrivals);
                }
            };
        });
        return count == null ? 0 : count;
    }

    /** Whether an admission handles the event without the queue, so no handler of the queue has to read it. */
    private boolean handlesOnArrival(String subject) {
        return resolver.parse(subject).filter(admissions::containsKey).isPresent();
    }

    private @Nullable EventAdmission admission(IntegrationKind kind, String subject) {
        return resolver.parse(subject).map(admissions::get).orElseGet(() -> admissions.get(kind));
    }

    private static Arrival arrival(
            @Nullable Long workspaceId,
            @Nullable Long connectionId,
            IntegrationKind kind,
            VerifiedEvent event,
            String deliveryKey,
            String serverUrl,
            @Nullable Long serverId,
            long lifecycle,
            Map<String, String> traceContext,
            byte[] body) {
        ProviderEvent.@Nullable Sender sender = switch (event.sender()) {
            case VerifiedEvent.Webhook w ->
                new ProviderEvent.Webhook(
                        w.serverUrl(),
                        w.workspaceId(),
                        w.connectionId(),
                        w.groupId(),
                        w.registration(),
                        w.hook(),
                        w.projectId(),
                        lifecycle);
            case VerifiedEvent.Subscription s -> new ProviderEvent.Subscription(s.route());
            case VerifiedEvent.Installation _ -> null;
            case VerifiedEvent.Team _ -> null;
            case null -> null;
        };
        return new Arrival(
                workspaceId,
                kind,
                event.subject(),
                deliveryKey,
                event.onlyRemoves(),
                new ProviderEvent.Details(serverId, serverUrl, sender, event.about(), traceContext, connectionId),
                body);
    }

    private void rejected(String provider, String reason) {
        log.info("Webhook admission refused: provider={}, reason={}", provider, reason);
        meters.counter(InboxMetricNames.WEBHOOK_REJECTED, "provider", provider, "reason", reason)
                .increment();
    }

    @PreDestroy
    void close() {
        stores.shutdownNow();
    }
}
