package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSetup;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSetup.Binding;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSetup.Creation;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSetup.NewWebhook;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSetup.Plan;
import de.tum.cit.aet.hephaestus.platform.errors.PublicAddressNotConfirmedException;
import de.tum.cit.aet.hephaestus.platform.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryMonitorSources;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import java.time.Duration;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;

/**
 * Gives a connection the webhooks that it needs. The provider's {@link WebhookSetup} compares and creates. This class
 * records each creation before it is sent, stores the webhooks, and requests the removal of the ones that they replace.
 *
 * <p>A webhook is never edited: the stored one stays, or a new one replaces it. The new one is stored only if the
 * connection is still the one that the check started from, and the same transaction requests the removal of the earlier
 * one. A failed creation thus keeps the earlier webhook.
 *
 * <p>While a stored webhook posts to another public address, nothing is created or removed: a restored copy of the
 * database holds the webhooks, and the credential, of the instance that it was copied from.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Slf4j
public class WebhookRegistrar {
    private final ConnectionService connections;
    private final ConnectionResources resources;
    private final ProviderResourceRegistrations registrations;
    private final WorkspaceProviderAccounts accounts;
    private final RepositoryMonitorSources monitors;
    private final ConnectionProblemService problems;
    private final ClusterLock locks;

    /**
     * What the provider refused when it was last asked, for each connection. It is in memory, so after a restart, and on
     * another server, the provider answers once more.
     */
    private final Map<Long, Refusals> refusals = new ConcurrentHashMap<>();

    private record Refusals(long credentialsGeneration, Set<Long> projectIds) {}

    public enum Outcome {
        COMPLETE,
        /** The provider refused the webhook of some projects, or a replacement. The others are in place. */
        PARTLY_REFUSED,
        REFUSED,
        /** Another server can be using a stored webhook. */
        LEFT_ALONE,
        NO_ANSWER,
        /** The connection or its webhooks changed since the check read them. */
        SUPERSEDED,
        /** Another check of this connection runs and does the work. */
        IN_PROGRESS,
        PUBLIC_ADDRESS_NOT_CONFIRMED,
        /** There is no active connection, or it has no credential or no account. */
        NOT_USABLE
    }

    /**
     * Whether the active connection has no webhook where it needs one, or one that it no longer needs. It asks the
     * provider nothing. What the provider refused under this credential is not missing.
     *
     * <p>While the provider refuses the credential, while the credential cannot be read, or while a webhook posts to
     * another public address, only the check that reads every webhook back tries again.
     */
    boolean isMissing(long workspaceId, WebhookSetup setup) {
        Connection connection =
                connections.findActive(workspaceId, setup.kind()).orElse(null);
        if (connection == null || waitsForReadBack(connection)) return false;
        Binding binding = bind(connection);
        WebhookSet stored = binding.stored();
        Set<Long> monitored = binding.monitoredProjects();
        // The page names a project without a webhook until it is no longer monitored.
        if (!monitored.containsAll(connection.projectsWithoutWebhook())) return true;
        Refusals known = refusals.get(connection.getId());
        boolean asked = known != null && known.credentialsGeneration() == connection.getCredentialsGeneration();
        if (stored.single().isPresent()) {
            return !asked && !setup.isCurrent(binding, stored.single().get());
        }
        if (!monitored.containsAll(projectsOf(stored, webhook -> true))) return true;
        if (stored.hooks().isEmpty() && !asked) return true;
        Set<Long> current = projectsOf(stored, webhook -> setup.isCurrent(binding, webhook));
        Set<Long> refused = asked && known != null ? known.projectIds() : Set.of();
        return monitored.stream().anyMatch(project -> !current.contains(project) && !refused.contains(project));
    }

    private static boolean waitsForReadBack(Connection connection) {
        return connection.getCredentialsReencryptionFailedAt() != null
                || connection.hasReported(ConnectionProblemType.CREDENTIAL_REFUSED)
                || connection.hasReported(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
    }

    private static Set<Long> projectsOf(WebhookSet stored, Predicate<Hook> accepted) {
        return stored.projectHooks().stream()
                .filter(accepted)
                .map(webhook -> Objects.requireNonNull(webhook.projectId()))
                .collect(Collectors.toSet());
    }

    /**
     * Creates what is missing and removes what is no longer needed. Checks of one connection run one after the other on
     * every server, because each reads the stored webhooks and then writes them back.
     *
     * @param readBack whether to read each stored webhook at the provider, and its last delivery
     * @param wait     how long to wait for another check of the same connection
     */
    public Outcome check(long workspaceId, WebhookSetup setup, boolean readBack, Duration wait) {
        Assert.state(
                !TransactionSynchronizationManager.isActualTransactionActive(),
                "Provider calls require no active transaction");
        Long connectionId = connections
                .findActive(workspaceId, setup.kind())
                .map(Connection::getId)
                .orElse(null);
        if (connectionId == null) return Outcome.NOT_USABLE;
        return locks.call("connection-webhooks:" + connectionId, wait, () -> checkLocked(workspaceId, setup, readBack))
                .orElse(Outcome.IN_PROGRESS);
    }

    private Outcome checkLocked(long workspaceId, WebhookSetup setup, boolean readBack) {
        Connection connection =
                connections.findActive(workspaceId, setup.kind()).orElse(null);
        if (connection == null) return Outcome.NOT_USABLE;
        Binding binding = bind(connection);
        // A stored address does not show that somebody changed the webhook, so a shown problem is checked at the
        // provider.
        boolean readAll = readBack
                || connection.hasReported(ConnectionProblemType.WEBHOOK_UNAVAILABLE)
                || connection.hasReported(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
        Outcome outcome;
        try {
            outcome = switch (plan(setup, binding, readAll)) {
                case Plan.Keep keep -> keep(connection, binding, keep.reason());
                case Plan.Change change -> new Check(setup, connection, binding, change).run();
            };
        } catch (ObjectOptimisticLockingFailureException changed) {
            return Outcome.SUPERSEDED;
        } catch (PublicAddressNotConfirmedException stopped) {
            // The stored webhooks stay as they are, and the connection has no problem of its own.
            return Outcome.PUBLIC_ADDRESS_NOT_CONFIRMED;
        }
        if (readBack && (outcome == Outcome.COMPLETE || outcome == Outcome.PARTLY_REFUSED)) {
            readDeliveries(workspaceId, setup, connection.getId());
        }
        return outcome;
    }

    private static Plan plan(WebhookSetup setup, Binding binding, boolean readBack) {
        try {
            return setup.plan(binding, readBack);
        } catch (RuntimeException failure) {
            log.warn(
                    "Webhook check failed: workspaceId={}, kind={}, failure={}",
                    binding.ref().workspaceId(),
                    setup.kind(),
                    failure.getClass().getSimpleName());
            return new Plan.Keep(WebhookSetup.Reason.NO_ANSWER);
        }
    }

    private Binding bind(Connection connection) {
        var ref = connection.toRef();
        boolean source = ref.family() == IntegrationFamily.SCM;
        return new Binding(
                ref,
                connection.getLifecycleGeneration(),
                connection.getCredentialsGeneration(),
                connection.getConfig(),
                source
                        ? accounts.providerAccount(ref.workspaceId())
                                .map(WorkspaceProviderAccounts.ProviderAccount::accountLogin)
                                .orElse(null)
                        : null,
                source ? monitors.monitoredNativeIds(ref.workspaceId()) : Set.of(),
                registrations.hooks(ref.workspaceId(), ref.connectionId()));
    }

    private Outcome keep(Connection connection, Binding binding, WebhookSetup.Reason reason) {
        return switch (reason) {
            case OTHER_PUBLIC_ADDRESS -> {
                report(connection, ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS, true);
                report(connection, ConnectionProblemType.WEBHOOK_UNAVAILABLE, false);
                yield Outcome.LEFT_ALONE;
            }
            case NEWER_KEY -> Outcome.LEFT_ALONE;
            case REFUSED -> {
                remember(connection, binding.monitoredProjects());
                refuse(connection, Set.of());
                yield Outcome.REFUSED;
            }
            case NO_ANSWER -> Outcome.NO_ANSWER;
            case NOT_USABLE -> Outcome.NOT_USABLE;
        };
    }

    private void remember(Connection connection, Set<Long> projectIds) {
        refusals.put(connection.getId(), new Refusals(connection.getCredentialsGeneration(), Set.copyOf(projectIds)));
    }

    /** @param projectIds the projects without a webhook, or none if the connection has no webhook at all */
    private void refuse(Connection connection, Set<Long> projectIds) {
        problems.reportRefusedWebhooks(connection.getId(), connection.toRef().workspaceId(), projectIds);
        report(connection, ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS, false);
    }

    /** The connection read before the requests only spares a write. The problem service decides under the lock. */
    private void report(Connection connection, ConnectionProblemType type, boolean found) {
        if (connection.hasReported(type) != found) {
            problems.report(connection.getId(), connection.toRef().workspaceId(), type, !found);
        }
    }

    private void readDeliveries(long workspaceId, WebhookSetup setup, long connectionId) {
        Binding binding = connections
                .findActive(workspaceId, setup.kind())
                .filter(connection -> connection.getId() == connectionId)
                .map(this::bind)
                .orElse(null);
        if (binding == null || binding.stored().hooks().isEmpty()) return;
        setup.readDeliveries(binding)
                .ifPresent(deliveries -> problems.observeDeliveries(
                        connectionId, workspaceId, binding.stored(), failuresOf(deliveries), deliveries.complete()));
    }

    private static Set<ConnectionProblemType> failuresOf(WebhookSetup.Deliveries deliveries) {
        var failures = EnumSet.noneOf(ConnectionProblemType.class);
        if (deliveries.notConnected()) failures.add(ConnectionProblemType.WEBHOOK_CONNECTION_ERROR);
        if (deliveries.answeredError()) failures.add(ConnectionProblemType.WEBHOOK_HTTP_ERROR);
        return failures;
    }

    /** One run of a plan. {@link #stored} holds the webhooks as this run left them, so another writer stops it. */
    private final class Check {
        private final WebhookSetup setup;
        private final Connection connection;
        private final Binding binding;
        private final Plan.Change change;
        private final long workspaceId;
        private final long connectionId;
        private final Set<Long> refused;
        private WebhookSet stored;

        /** Created webhooks that replace the stored ones together, by the record of each. */
        private final Map<UUID, Hook> waiting = new LinkedHashMap<>();

        Check(WebhookSetup setup, Connection connection, Binding binding, Plan.Change change) {
            this.setup = setup;
            this.connection = connection;
            this.binding = binding;
            this.change = change;
            this.workspaceId = binding.ref().workspaceId();
            this.connectionId = binding.ref().connectionId();
            this.refused = new HashSet<>(change.refused());
            this.stored = binding.stored();
        }

        Outcome run() {
            // A plan exists only if every stored webhook posts here or is gone.
            report(connection, ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS, false);
            if (!recordOwnership()) return Outcome.SUPERSEDED;
            releaseUnmonitored();
            try {
                Outcome stopped = create();
                if (stopped != null) return stopped;
            } finally {
                discardWaiting();
            }
            return finish();
        }

        private boolean recordOwnership() {
            for (var shown : change.ownership().entrySet()) {
                if (!registrations.recordOwnership(
                        workspaceId, connectionId, connection.getVersion(), shown.getKey(), shown.getValue())) {
                    return false;
                }
                stored = stored.withOwnership(shown.getKey(), shown.getValue());
            }
            return true;
        }

        /**
         * Requests the removal of the webhook of each project that is no longer monitored. A webhook that serves the whole
         * account is never one of them.
         */
        private void releaseUnmonitored() {
            Predicate<Hook> released = webhook ->
                    webhook.projectId() != null && !binding.monitoredProjects().contains(webhook.projectId());
            WebhookSet kept = stored.without(released);
            if (kept.equals(stored)) return;
            registrations.releaseHooks(
                    workspaceId,
                    connectionId,
                    connection.getLifecycleGeneration(),
                    connection.getCredentialsGeneration(),
                    stored,
                    released);
            stored = kept;
        }

        /** Creates the webhooks of the plan. It returns why it stopped, or {@code null} after the last one. */
        private @Nullable Outcome create() {
            boolean joins = change.target() == Target.PROJECT
                    && (stored.registration() == null || stored.registration().equals(change.registration()));
            for (NewWebhook webhook : change.create()) {
                UUID request = registrations.beginRegistration(
                        workspaceId,
                        connectionId,
                        connection.getLifecycleGeneration(),
                        connection.getCredentialsGeneration(),
                        stored,
                        resource(webhook.created(webhook.id().toString()), ResourceType.REGISTRATION));
                switch (send(webhook)) {
                    case Creation.Created created -> {
                        Hook hook = webhook.created(created.nativeId());
                        if (!joins) {
                            waiting.put(request, hook);
                        } else if (!registrations.completeRegistration(
                                workspaceId,
                                connectionId,
                                request,
                                resource(hook, null),
                                held -> held.withProjectHook(change.registration(), hook))) {
                            return Outcome.SUPERSEDED;
                        } else {
                            stored = stored.withProjectHook(change.registration(), hook);
                        }
                    }
                    case Creation.NotCreated answer -> {
                        // An instance admin must not be asked to look for a webhook that the provider never made.
                        registrations.cancelRegistration(workspaceId, connectionId, request);
                        if (!answer.lasting()) return Outcome.NO_ANSWER;
                        if (webhook.projectId() == null) return refusedForAll();
                        refused.add(webhook.projectId());
                    }
                    case Creation.Unknown _ -> {
                        return Outcome.NO_ANSWER;
                    }
                }
                // The stored webhook serves every project, so a part of them cannot replace it.
                if (!waiting.isEmpty() && !refused.isEmpty()) return null;
            }
            return waiting.isEmpty() || adoptWaiting() ? null : Outcome.SUPERSEDED;
        }

        private Creation send(NewWebhook webhook) {
            try {
                return setup.create(binding, webhook);
            } catch (RuntimeException failure) {
                log.warn(
                        "Webhook creation failed: workspaceId={}, kind={}, failure={}",
                        workspaceId,
                        setup.kind(),
                        failure.getClass().getSimpleName());
                return new Creation.Unknown();
            }
        }

        private boolean adoptWaiting() {
            var created = resourcesOf(waiting);
            WebhookSet next = new WebhookSet(
                    change.registration(),
                    change.target(),
                    change.create().getFirst().route(),
                    List.copyOf(waiting.values()));
            boolean adopted = registrations.completeRegistrations(workspaceId, connectionId, created, held -> next);
            // Adopted or not, the registrations took care of every one of them.
            waiting.clear();
            if (adopted) stored = next;
            return adopted;
        }

        /** Requests the removal of webhooks that nothing will store. One that fails here is found by a later look. */
        private void discardWaiting() {
            resourcesOf(waiting).forEach((request, resource) -> {
                try {
                    registrations.discardRegistration(workspaceId, connectionId, request, resource);
                } catch (RuntimeException failure) {
                    log.warn(
                            "Could not discard a new webhook: workspaceId={}, kind={}, failure={}",
                            workspaceId,
                            setup.kind(),
                            failure.getClass().getSimpleName());
                }
            });
            waiting.clear();
        }

        private Map<UUID, Resource> resourcesOf(Map<UUID, Hook> created) {
            var found = new LinkedHashMap<UUID, Resource>();
            created.forEach((request, hook) -> found.put(request, resource(hook, null)));
            return found;
        }

        /** The identity of a webhook at the provider, or of its record under another {@code type}. */
        private Resource resource(Hook hook, @Nullable ResourceType type) {
            Resource named = resources.hookResource(setup.kind(), binding.config(), WebhookSet.NONE, hook);
            return type == null
                    ? named
                    : new Resource(
                            named.kind(),
                            named.origin(),
                            type,
                            named.parentId(),
                            named.resourceId(),
                            named.ownershipHash());
        }

        private Outcome refusedForAll() {
            remember(connection, binding.monitoredProjects());
            // The earlier webhook can still deliver.
            if (stored.hooks().isEmpty()) refuse(connection, Set.of());
            return Outcome.REFUSED;
        }

        private Outcome finish() {
            if (change.target() == Target.PROJECT) remember(connection, refused);
            else refusals.remove(connectionId);
            Set<Long> without = new HashSet<>(refused);
            without.removeAll(change.delivering());
            // A webhook of the whole account that the provider hides can serve every project or none of them.
            if (!without.isEmpty()
                    && stored.single().isPresent()
                    && !without.containsAll(binding.monitoredProjects())) {
                return Outcome.PARTLY_REFUSED;
            }
            if (without.isEmpty()) {
                report(connection, ConnectionProblemType.WEBHOOK_UNAVAILABLE, false);
                return refused.isEmpty() ? Outcome.COMPLETE : Outcome.PARTLY_REFUSED;
            }
            boolean none = without.containsAll(binding.monitoredProjects());
            refuse(connection, none ? Set.of() : without);
            return none ? Outcome.REFUSED : Outcome.PARTLY_REFUSED;
        }
    }
}
