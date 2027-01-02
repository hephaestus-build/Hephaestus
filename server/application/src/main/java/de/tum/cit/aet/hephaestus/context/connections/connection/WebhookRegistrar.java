package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup.Binding;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup.Creation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup.NewWebhook;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup.Plan;
import de.tum.cit.aet.hephaestus.context.connections.rules.Upkeep;
import de.tum.cit.aet.hephaestus.context.connections.rules.Upkeep.Question;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.platform.jobs.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.PublicAddressNotConfirmedException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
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
    private final ConnectionWebhooks webhooks;
    private final WorkspaceProviderAccounts accounts;
    private final Workspaces workspaces;
    private final ConnectedRepositories repositories;
    private final ConnectionProblemService problems;
    private final ClusterLock locks;
    private final Clock clock;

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
     * Whether a check has something to do: a webhook is missing, no longer needed or not confirmed. It asks the provider
     * nothing. After a check that did not confirm every webhook, it waits longer each time, but not when the credential
     * or the monitored projects changed since.
     *
     * <p>While the provider refuses the credential, or while the server cannot read it, no request can help. The
     * connection shows that problem, and its end makes the check due.
     */
    boolean isDue(long workspaceId, long connectionId, WebhookSetup setup) {
        Connection connection = findActive(workspaceId, connectionId, setup).orElse(null);
        if (connection == null || !hasUsableCredential(connection)) return false;
        Binding binding = bind(connection);
        return questionOf(binding)
                .due(
                        connection.webhookWait(),
                        clock.instant(),
                        connection.hasReported(ConnectionProblemType.WEBHOOK_UNAVAILABLE)
                                || connection.hasReported(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS),
                        isStored(setup, binding));
    }

    /**
     * Whether a new credential makes the check due. A connection that just started is no such case: it gets its first
     * credential with its start, and that start registers its first webhook. A second check at the same time would
     * create a webhook that is not kept.
     *
     * <p>With webhooks of projects, each new credential makes the check due, because it can allow one webhook for the
     * whole account.
     */
    boolean isDueAgain(long workspaceId, long connectionId, WebhookSetup setup) {
        Connection connection = findActive(workspaceId, connectionId, setup).orElse(null);
        if (connection == null) return false;
        WebhookSet stored = registrations.hooks(workspaceId, connection.getId());
        if (!stored.projectHooks().isEmpty()) return hasUsableCredential(connection);
        return (connection.webhookWait() != null
                        || connection.hasReported(ConnectionProblemType.WEBHOOK_UNAVAILABLE)
                        || !stored.hooks().isEmpty())
                && isDue(workspaceId, connectionId, setup);
    }

    /** A suspended or purged workspace and a paused connection must not call the provider, so neither has one here. */
    private Optional<Connection> findActive(long workspaceId, long connectionId, WebhookSetup setup) {
        return workspaces
                .find(workspaceId)
                .filter(WorkspaceFacts::active)
                .flatMap(ignored -> connections.findInWorkspace(workspaceId, connectionId))
                .filter(row -> row.getState() == ConnectionState.ACTIVE
                        && !row.isPaused()
                        && row.getKind().equals(setup.kind()));
    }

    private static boolean hasUsableCredential(Connection connection) {
        return connection.getCredentialsReencryptionFailedAt() == null
                && !connection.hasReported(ConnectionProblemType.CREDENTIAL_REFUSED);
    }

    /** Whether the connection stores each webhook that it needs, and no other. The provider can still have lost one. */
    private static boolean isStored(WebhookSetup setup, Binding binding) {
        WebhookSet stored = binding.stored();
        var coverage = setup.subscriptionsComplete(binding);
        if (coverage.isPresent()) return coverage.orElseThrow();
        return Upkeep.complete(
                stored.hooks().stream().allMatch(webhook -> setup.isCurrent(binding, webhook)),
                stored.single().isPresent(),
                projectsOf(stored.projectHooks()),
                binding.monitoredProjects());
    }

    private static Question questionOf(Binding binding) {
        return new Question(binding.credentialsGeneration(), binding.monitoredProjects());
    }

    private static Set<Long> projectsOf(Collection<Hook> webhooks) {
        return webhooks.stream()
                .map(webhook -> Objects.requireNonNull(webhook.projectId()))
                .collect(Collectors.toSet());
    }

    /** Checks an unambiguous connection of this tool. */
    public Outcome check(long workspaceId, WebhookSetup setup, boolean readBack, Duration wait) {
        return connections
                .findActive(workspaceId, setup.kind())
                .map(connection -> check(workspaceId, connection.getId(), setup, readBack, wait))
                .orElse(Outcome.NOT_USABLE);
    }

    /**
     * Creates what is missing and removes what is no longer needed. Checks of one connection run one after the other on
     * every server, because each reads the stored webhooks and then writes them back.
     *
     * @param readBack whether to read each stored webhook at the provider, and its last delivery
     * @param wait     how long to wait for another check of the same connection
     */
    public Outcome check(long workspaceId, long connectionId, WebhookSetup setup, boolean readBack, Duration wait) {
        return lockAndCheck(
                workspaceId,
                connectionId,
                setup,
                wait,
                () -> checkLocked(workspaceId, connectionId, setup, readBack, false));
    }

    /**
     * The check after a new credential. It first asks for one webhook of the account in place of stored project
     * webhooks. If the provider allows none, the ordinary check follows, and it finds everything as it was.
     *
     * @param syncFollows whether the caller starts a sync after this check. That sync also reads what a missing webhook
     *                    did not deliver, so the check starts none for it
     */
    Outcome checkAfterNewCredential(
            long workspaceId,
            long connectionId,
            WebhookSetup setup,
            boolean readBack,
            Duration wait,
            boolean syncFollows) {
        return lockAndCheck(
                workspaceId,
                connectionId,
                setup,
                wait,
                () -> replacesProjectWebhooks(workspaceId, connectionId, setup, syncFollows)
                        ? Outcome.COMPLETE
                        : checkLocked(workspaceId, connectionId, setup, readBack, syncFollows));
    }

    private Outcome lockAndCheck(
            long workspaceId, long connectionId, WebhookSetup setup, Duration wait, Supplier<Outcome> check) {
        Assert.state(
                !TransactionSynchronizationManager.isActualTransactionActive(),
                "Provider calls require no active transaction");
        if (findActive(workspaceId, connectionId, setup).isEmpty()) return Outcome.NOT_USABLE;
        return locks.call("connection-webhooks:" + connectionId, wait, check).orElse(Outcome.IN_PROGRESS);
    }

    /**
     * As in {@link #checkLocked}, a change by another writer repeats the try at once. Otherwise, the next try
     * would wait for the next credential.
     */
    private boolean replacesProjectWebhooks(
            long workspaceId, long connectionId, WebhookSetup setup, boolean syncFollows) {
        Outcome first = replaceOnce(workspaceId, connectionId, setup, syncFollows);
        Outcome last = first == Outcome.SUPERSEDED ? replaceOnce(workspaceId, connectionId, setup, syncFollows) : first;
        return last == Outcome.COMPLETE;
    }

    /** A try that fails shows no problem, because the project webhooks still deliver. */
    private Outcome replaceOnce(long workspaceId, long connectionId, WebhookSetup setup, boolean syncFollows) {
        Connection connection = findActive(workspaceId, connectionId, setup).orElse(null);
        if (connection == null) return Outcome.NOT_USABLE;
        Binding binding = bind(connection);
        if (binding.stored().projectHooks().isEmpty()) return Outcome.LEFT_ALONE;
        try {
            Plan.Change change = setup.inPlaceOfProjectWebhooks(binding).orElse(null);
            if (change == null) return Outcome.LEFT_ALONE;
            return new Check(setup, connection, binding, change, syncFollows).replace();
        } catch (ObjectOptimisticLockingFailureException changed) {
            return Outcome.SUPERSEDED;
        } catch (RuntimeException failure) {
            log.warn(
                    "Could not replace the project webhooks: workspaceId={}, kind={}, failure={}",
                    workspaceId,
                    setup.kind(),
                    failure.getClass().getSimpleName());
            return Outcome.NO_ANSWER;
        }
    }

    /**
     * A webhook that was created before another writer changed the connection is not kept. That writer checked no
     * webhook, so the check runs once more at once. A new connection would otherwise wait for its first webhook, and
     * nothing would read what happened meanwhile.
     */
    private Outcome checkLocked(
            long workspaceId, long connectionId, WebhookSetup setup, boolean readBack, boolean syncFollows) {
        Outcome first = checkOnce(workspaceId, connectionId, setup, readBack, syncFollows, false);
        return first == Outcome.SUPERSEDED
                ? checkOnce(workspaceId, connectionId, setup, readBack, syncFollows, true)
                : first;
    }

    /** @param last whether nothing repeats this check at once, so a change by another writer leaves it for later */
    private Outcome checkOnce(
            long workspaceId,
            long connectionId,
            WebhookSetup setup,
            boolean readBack,
            boolean syncFollows,
            boolean last) {
        Connection connection = findActive(workspaceId, connectionId, setup).orElse(null);
        if (connection == null) return Outcome.NOT_USABLE;
        Binding binding = bind(connection);
        // A stored address does not show that the provider still has the webhook, so an open question is asked there.
        boolean readAll = readBack
                || connection.webhookWait() != null
                || connection.hasReported(ConnectionProblemType.WEBHOOK_UNAVAILABLE)
                || connection.hasReported(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS);
        Outcome outcome;
        try {
            outcome = switch (plan(setup, binding, readAll)) {
                case Plan.Keep keep -> keep(setup, connection, binding, keep.reason());
                case Plan.Change change -> new Check(setup, connection, binding, change, syncFollows).run();
            };
        } catch (ObjectOptimisticLockingFailureException changed) {
            outcome = Outcome.SUPERSEDED;
        } catch (PublicAddressNotConfirmedException stopped) {
            // The stored webhooks stay as they are, and the connection has no problem of its own.
            return Outcome.PUBLIC_ADDRESS_NOT_CONFIRMED;
        }
        if (outcome == Outcome.SUPERSEDED && last) postpone(connection, binding);
        if (readBack && (outcome == Outcome.COMPLETE || outcome == Outcome.PARTLY_REFUSED)) {
            readDeliveries(workspaceId, connectionId, setup);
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
                connection.getRoot() != null
                        ? connection.getRoot().path()
                        : source
                                ? accounts.providerAccount(ref.workspaceId(), ref.connectionId())
                                        .map(WorkspaceProviderAccounts.ProviderAccount::accountLogin)
                                        .orElse(null)
                                : null,
                source ? repositories.followedIds(ref.workspaceId(), ref.connectionId()) : Set.of(),
                registrations.hooks(ref.workspaceId(), ref.connectionId()));
    }

    private Outcome keep(WebhookSetup setup, Connection connection, Binding binding, WebhookSetup.Reason reason) {
        return switch (reason) {
            case OTHER_PUBLIC_ADDRESS -> {
                postpone(connection, binding);
                report(connection, ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS, true);
                report(connection, ConnectionProblemType.WEBHOOK_UNAVAILABLE, false);
                yield Outcome.LEFT_ALONE;
            }
            case REFUSED -> {
                postpone(connection, binding);
                report(connection, ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS, false);
                showUnconfirmed(connection, Set.of(), true);
                yield Outcome.REFUSED;
            }
            case NEWER_KEY -> {
                // In a rolling update, the server with that key receives, and this one ends before the next try.
                leaveUnconfirmed(setup, connection, binding, true);
                yield Outcome.LEFT_ALONE;
            }
            case NO_ANSWER -> {
                leaveUnconfirmed(setup, connection, binding, isStored(setup, binding));
                yield Outcome.NO_ANSWER;
            }
            case NOT_USABLE -> Outcome.NOT_USABLE;
        };
    }

    /** @param confirmedBefore whether the first try without a result shows no problem, because the webhooks delivered before */
    private void leaveUnconfirmed(WebhookSetup setup, Connection connection, Binding binding, boolean confirmedBefore) {
        boolean again = connection.webhookWait() != null;
        postpone(connection, binding);
        if (!again && confirmedBefore) return;
        // The connection shows that problem until the provider answers otherwise.
        if (connection.hasReported(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS)) return;
        Set<Long> without = new HashSet<>(binding.monitoredProjects());
        without.removeAll(projectsOf(binding.stored().projectHooks().stream()
                .filter(webhook -> setup.isCurrent(binding, webhook))
                .toList()));
        boolean some = !binding.stored().projectHooks().isEmpty() && !without.containsAll(binding.monitoredProjects());
        showUnconfirmed(connection, some ? without : Set.of(), false);
    }

    private void postpone(Connection connection, Binding binding) {
        webhooks.storeWait(
                connection,
                questionOf(binding)
                        .postpone(connection.webhookWait(), clock.instant(), hasUsableCredential(connection)));
    }

    /**
     * Shows that webhooks are not confirmed, unless the connection already shows why Hephaestus cannot ask.
     *
     * @param projectIds the projects without a confirmed webhook, or none if the whole connection has none
     * @param refused    whether the provider refused one of them
     */
    private void showUnconfirmed(Connection connection, Set<Long> projectIds, boolean refused) {
        long workspaceId = connection.toRef().workspaceId();
        if (hasUsableCredential(connection)
                && (!connection.hasAnnounced(ConnectionProblemType.WEBHOOK_UNAVAILABLE)
                        || !connection.projectsWithoutWebhook().equals(projectIds))) {
            problems.reportUnconfirmedWebhooks(connection.fencingToken(), workspaceId, projectIds, refused);
        }
    }

    /** The connection read before the requests only spares a write. The problem service decides under the lock. */
    private void report(Connection connection, ConnectionProblemType type, boolean found) {
        if (connection.hasReported(type) != found) {
            problems.observeWebhooks(
                    connection.fencingToken(), connection.toRef().workspaceId(), type, !found);
        }
    }

    private void readDeliveries(long workspaceId, long connectionId, WebhookSetup setup) {
        Binding binding =
                findActive(workspaceId, connectionId, setup).map(this::bind).orElse(null);
        if (binding == null || binding.stored().hooks().isEmpty()) return;
        try {
            setup.readDeliveries(binding)
                    .ifPresent(deliveries -> problems.observeDeliveries(
                            connectionId,
                            workspaceId,
                            binding.stored(),
                            failuresOf(deliveries),
                            deliveries.complete()));
        } catch (RuntimeException failure) {
            // What an earlier check found stays shown, and the webhooks themselves are checked already.
            log.warn(
                    "Webhook deliveries could not be read: workspaceId={}, kind={}, failure={}",
                    workspaceId,
                    setup.kind(),
                    failure.getClass().getSimpleName());
        }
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
        private final boolean syncFollows;

        /** The webhooks of the plan that the connection does not store yet. */
        private final Set<NewWebhook> missing;

        private WebhookSet stored;

        /** Created webhooks that replace the stored ones together, by the record of each. */
        private final Map<UUID, Hook> waiting = new LinkedHashMap<>();

        Check(WebhookSetup setup, Connection connection, Binding binding, Plan.Change change, boolean syncFollows) {
            this.syncFollows = syncFollows;
            this.setup = setup;
            this.connection = connection;
            this.binding = binding;
            this.change = change;
            this.workspaceId = binding.ref().workspaceId();
            this.connectionId = binding.ref().connectionId();
            this.refused = new HashSet<>(change.refused());
            this.missing = new LinkedHashSet<>(change.create());
            this.stored = binding.stored();
        }

        Outcome run() {
            // Before the report, because that changes the row, and the ownership is recorded only on the row as read.
            if (!recordOwnership()) return Outcome.SUPERSEDED;
            // A plan exists only if every stored webhook posts here or is gone.
            report(connection, ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS, false);
            releaseUnmonitored();
            try {
                Outcome stopped = create();
                if (stopped == Outcome.SUPERSEDED) return stopped;
                conclude(stopped);
                return stopped == null ? outcome() : stopped;
            } finally {
                discardWaiting();
                // Also when the check stopped early: the next one finds the stored webhooks in order and no gap.
                if (!syncFollows && endsGap()) problems.reportRestoredAccess(connection.fencingToken(), workspaceId);
            }
        }

        /** Creates one webhook in place of the stored ones. If that fails, the run records nothing about the stored ones. */
        Outcome replace() {
            try {
                Outcome stopped = create();
                if (stopped != null) return stopped;
                report(connection, ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS, false);
                conclude(null);
                if (!syncFollows && endsGap()) problems.reportRestoredAccess(connection.fencingToken(), workspaceId);
                return Outcome.COMPLETE;
            } finally {
                discardWaiting();
            }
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
            Predicate<Hook> released = webhook -> webhook.subscription() != null
                    ? !change.delivering().contains(webhook.id())
                    : webhook.projectId() != null
                            && !binding.monitoredProjects().contains(webhook.projectId());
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
                            missing.remove(webhook);
                        }
                    }
                    case Creation.NotCreated answer -> {
                        // An instance admin must not be asked to look for a webhook that the provider never made.
                        registrations.cancelRegistration(workspaceId, connectionId, request);
                        if (!answer.lasting()) return Outcome.NO_ANSWER;
                        if (webhook.projectId() == null) return Outcome.REFUSED;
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
            var nextHooks = new ArrayList<>(waiting.values());
            if (change.target() == Target.SUBSCRIPTION && change.registration().equals(stored.registration())) {
                if (!Objects.equals(stored.route(), change.create().getFirst().route()))
                    throw new IllegalArgumentException("A registration cannot change its route");
                nextHooks.addAll(stored.hooks());
            }
            WebhookSet next = new WebhookSet(
                    change.registration(),
                    change.target(),
                    change.create().getFirst().route(),
                    List.copyOf(nextHooks));
            boolean adopted = registrations.completeRegistrations(workspaceId, connectionId, created, held -> next);
            // Adopted or not, the registrations took care of every one of them.
            waiting.clear();
            if (adopted) {
                stored = next;
                missing.clear();
            }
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

        private Map<UUID, ProviderResource> resourcesOf(Map<UUID, Hook> created) {
            var found = new LinkedHashMap<UUID, ProviderResource>();
            created.forEach((request, hook) -> found.put(request, resource(hook, null)));
            return found;
        }

        /** The identity of a webhook at the provider, or of its record under another {@code type}. */
        private ProviderResource resource(Hook hook, @Nullable ResourceType type) {
            ProviderResource named = resources.hookResource(setup.kind(), binding.config(), WebhookSet.NONE, hook);
            return type == null
                    ? named
                    : new ProviderResource(
                            named.kind(),
                            named.origin(),
                            type,
                            named.parentId(),
                            named.resourceId(),
                            named.ownershipHash());
        }

        /**
         * Shows which webhooks are not confirmed and when to ask again, or that every one is. A webhook that still
         * delivers while its replacement is missing is no problem, but Hephaestus asks for the replacement again.
         */
        private void conclude(@Nullable Outcome stopped) {
            if (!stored.equals(binding.stored())) {
                log.info(
                        "Webhooks changed: workspaceId={}, kind={}, before={}, now={}",
                        workspaceId,
                        setup.kind(),
                        binding.stored().hooks().size(),
                        stored.hooks().size());
            }
            // A connection without a webhook, as in a tier without group webhooks while no project is monitored, has
            // nothing that a stored webhook could confirm.
            if (!missing.isEmpty() || !refused.isEmpty() || stored.hooks().isEmpty()) postpone(connection, binding);
            else if (connection.webhookWait() != null) webhooks.endWait(workspaceId, connectionId);
            Set<Long> without = withoutWebhook();
            if (without == null) report(connection, ConnectionProblemType.WEBHOOK_UNAVAILABLE, false);
            else showUnconfirmed(connection, without, stopped == Outcome.REFUSED || hasRefusal(without));
        }

        /** Whether the provider refused the webhook of one of these projects, or of any while none has a webhook. */
        private boolean hasRefusal(Set<Long> without) {
            return without.isEmpty() ? !refused.isEmpty() : without.stream().anyMatch(refused::contains);
        }

        /** The projects without a confirmed webhook, none for the whole connection, or {@code null} if each has one. */
        private @Nullable Set<Long> withoutWebhook() {
            if (missing.isEmpty() && refused.isEmpty()) return null;
            Hook single = binding.stored().single().orElse(null);
            if (single != null) return change.delivering().contains(single.id()) ? null : Set.of();
            Set<Long> without = new HashSet<>(refused);
            for (NewWebhook webhook : missing) {
                if (webhook.projectId() == null) return Set.of();
                without.add(webhook.projectId());
            }
            binding.stored().projectHooks().stream()
                    .filter(webhook -> change.delivering().contains(webhook.id()))
                    .forEach(webhook -> without.remove(webhook.projectId()));
            if (without.isEmpty()) return null;
            return without.containsAll(binding.monitoredProjects()) ? Set.of() : without;
        }

        /** Whether a webhook delivers again that did not before, so that only a sync knows what changed meanwhile. */
        private boolean endsGap() {
            Set<Long> unconfirmedProjects = withoutWebhook();
            if (unconfirmedProjects != null && unconfirmedProjects.isEmpty()) return false;
            Set<Long> without = unconfirmedProjects == null ? Set.of() : unconfirmedProjects;
            if (connection.hasReported(ConnectionProblemType.WEBHOOK_UNAVAILABLE)) {
                Set<Long> before = connection.projectsWithoutWebhook();
                if (before.isEmpty() || !without.containsAll(before)) return true;
            }
            if (without.isEmpty() && connection.hasReported(ConnectionProblemType.WEBHOOK_AT_OTHER_ADDRESS))
                return true;
            Set<Long> created = new HashSet<>();
            for (NewWebhook webhook : change.create()) {
                if (webhook.projectId() != null && !missing.contains(webhook)) created.add(webhook.projectId());
            }
            boolean replacesAll = !change.create().isEmpty() && missing.isEmpty();
            return binding.stored().hooks().stream()
                    .filter(webhook -> !change.delivering().contains(webhook.id()))
                    .anyMatch(webhook -> (webhook.projectId() == null || change.target() != Target.PROJECT)
                            ? replacesAll
                            : created.contains(webhook.projectId()));
        }

        private Outcome outcome() {
            if (missing.isEmpty() && refused.isEmpty()) return Outcome.COMPLETE;
            // The stored webhook of the whole account can still serve some projects.
            boolean every = refused.containsAll(binding.monitoredProjects());
            return every && change.delivering().isEmpty() ? Outcome.REFUSED : Outcome.PARTLY_REFUSED;
        }
    }
}
