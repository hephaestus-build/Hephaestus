package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.connections.provider.ActiveSyncJobFence;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.repair.ProviderResourceRepairs;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Starts, resumes and ends a connection. Each way in ends in {@link #apply}, which owns the order: the locks, the check
 * for a recorded event, the erasure, the history entry and the state. {@link Connection#transitionTo} owns the state
 * guard. Same-state calls and recorded deliveries are no-ops.
 */
@Component
public class ConnectionLifecycle implements ProviderUninstalls {
    private static final Logger log = LoggerFactory.getLogger(ConnectionLifecycle.class);

    private final ConnectionRepository connectionRepository;
    private final ConnectionAuditRepository auditRepository;
    private final CredentialBundleConverter credentialConverter;
    private final ApplicationEventPublisher eventPublisher;
    private final ActiveSyncJobFence activeSyncJobs;
    private final SourceProviderNamespaces sourceNamespaces;
    private final Clock clock;
    private final ProviderResourceRepairs resourceRepairs;
    private final ProviderResourceRegistrations resourceRegistrations;
    private final PrivacyJournal journal;
    private final ConnectionLifecycleEffects lifecycleEffects;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ConnectionLifecycle(
            ConnectionRepository connectionRepository,
            ConnectionAuditRepository auditRepository,
            CredentialBundleConverter credentialConverter,
            ApplicationEventPublisher eventPublisher,
            ActiveSyncJobFence activeSyncJobs,
            SourceProviderNamespaces sourceNamespaces,
            Clock clock,
            ProviderResourceRepairs resourceRepairs,
            ProviderResourceRegistrations resourceRegistrations,
            PrivacyJournal journal) {
        this.connectionRepository = connectionRepository;
        this.auditRepository = auditRepository;
        this.credentialConverter = credentialConverter;
        this.eventPublisher = eventPublisher;
        this.activeSyncJobs = activeSyncJobs;
        this.sourceNamespaces = sourceNamespaces;
        this.clock = clock;
        this.resourceRepairs = resourceRepairs;
        this.resourceRegistrations = resourceRegistrations;
        this.journal = journal;
        this.lifecycleEffects = new ConnectionLifecycleEffects(eventPublisher);
    }

    /**
     * Transition the Connection to {@code req.next()}. Idempotent on same-state and on
     * duplicate {@code correlationId}; invalid transitions throw. Transitioning to
     * {@link IntegrationState#UNINSTALLED} clears credentials atomically.
     *
     * <p>Authoritative: a sync job in flight does NOT block this. Every caller here is the system or
     * the vendor stating a fact — workspace PURGE erasing credentials, a GitHub install replacing its
     * predecessor. None of them can be retried by a human
     * and none may be preempted by a background reconcile, so they win over the job and let it fail on
     * its own. Only the interactive admin door ({@link #disconnect}) fences, because only it has
     * someone to hand a 409 to.
     */
    @Transactional
    public Connection transition(Connection connection, TransitionRequest req) {
        return apply(connection, req, null, /* fenceOnActiveSyncJob */ false, /* retainForTeardown */ false);
    }

    /**
     * Admin-initiated disconnect: the one door that refuses to uninstall out from under a running sync.
     *
     * <p>The fence is here rather than in {@link #apply} because it trades availability for
     * tidiness — acceptable when an admin clicked a button and can be told "retry", never acceptable
     * for erasure or a vendor-driven uninstall.
     *
     * <p>It cannot wedge. Under the connection's lifecycle lock we first reap leases the hourly sweep
     * hasn't reached (so a job stranded by a pod crash frees the connection in minutes, not an hour —
     * the same inline reap "Sync now" already does), then request the surviving job's cancellation and
     * report it as a 409 naming that job id. The cancel request is durable even though we throw
     * ({@code noRollbackFor}), so this is a "retry in a moment", not a dead end: the runner aborts and
     * the admin's next click succeeds.
     *
     * <p>Once the fence and the state-machine check have passed, and while the row lock is still held,
     * the strategy erases the integration's local data in this transaction. A connection that is still
     * pending was never active and has no local data, so its end erases nothing and records no erasure:
     * the workspace's data belongs to its other connections. An erase failure propagates and rolls
     * everything back, leaving the connection ACTIVE with its credentials so the admin can
     * retry. Provider teardown is prepared from the stored credentials before they are cleared, but runs
     * only after the transition commits, so a rolled-back disconnect never touches the provider. It is
     * best effort: an unreachable provider must not keep an erased workspace connected.
     *
     * @throws ConnectionBusyException 409 — a sync job still holds the connection; its cancellation has
     *                                 been requested, so retrying shortly will succeed
     */
    @Transactional(noRollbackFor = ConnectionBusyException.class)
    public Connection disconnect(Connection connection, TransitionRequest req, @Nullable ConnectionStrategy strategy) {
        return disconnectAdmitted(connection, req, strategy, locked -> {});
    }

    /**
     * As {@link #disconnect(Connection, TransitionRequest, ConnectionStrategy)}. {@code admit} may refuse the connection
     * by throwing. It sees the row under the lifecycle lock, before a running job is asked to stop and before anything is
     * erased.
     */
    @Transactional(noRollbackFor = ConnectionBusyException.class)
    public Connection disconnect(
            Connection connection,
            TransitionRequest req,
            @Nullable ConnectionStrategy strategy,
            Consumer<Connection> admit) {
        return disconnectAdmitted(connection, req, strategy, admit);
    }

    private Connection disconnectAdmitted(
            Connection connection,
            TransitionRequest req,
            @Nullable ConnectionStrategy strategy,
            Consumer<Connection> admit) {
        if (req.next() != IntegrationState.UNINSTALLED) {
            throw new IllegalArgumentException("Disconnect must transition to UNINSTALLED");
        }
        if (strategy == null && !connection.getKind().readerOnly()) {
            throw new ConnectionModeConflictException(
                    "We could not disconnect this integration because it is turned off on this instance. "
                            + "Ask your instance operator to turn it on, then disconnect again.");
        }
        // One transition call: a reader-only kind without a strategy has no local data to erase or tear down.
        return apply(
                connection,
                req,
                admit,
                strategy == null
                        ? null
                        : locked -> {
                            // No transition leads back to PENDING, so this connection was never active.
                            if (locked.getState() == IntegrationState.PENDING) return;
                            var ref = ProviderResourceRepairs.ref(locked);
                            Objects.requireNonNull(strategy).eraseLocalData(ref);
                            // The erasure's fact commits with the erasure, and only a transition that erased records
                            // it.
                            ConnectionErasures.record(
                                    journal, Objects.requireNonNull(locked.getId()), ref.workspaceId());
                        },
                /* fenceOnActiveSyncJob */ true,
                /* retainForTeardown */ strategy != null);
    }

    /**
     * Disconnects for mandatory erasure without allowing a sync job to delay credential removal. {@code
     * revoke} runs with this transaction suspended, so its provider calls hold no transaction open; its
     * failure still propagates and rolls the transition back. Local data is then erased under the
     * lifecycle lock before the connection loses its source authority or credentials. Without {@code erase} the
     * connection has no local data of its own to erase, so the disconnect records no connection erasure.
     */
    @Transactional
    public Connection disconnectForErasure(Connection connection, TransitionRequest req, @Nullable Runnable erase) {
        if (req.next() != IntegrationState.UNINSTALLED) {
            throw new IllegalArgumentException("Disconnect must transition to UNINSTALLED");
        }
        return apply(
                connection,
                req,
                locked -> {
                    resourceRegistrations.requestRemoval(locked);
                    if (erase == null) return;
                    erase.run();
                    ConnectionErasures.record(
                            journal,
                            Objects.requireNonNull(locked.getId()),
                            locked.toRef().workspaceId());
                },
                /* fenceOnActiveSyncJob */ false, /* retainForTeardown */
                false);
    }

    /**
     * The provider already removed the installation. Only a new transition authorizes local cleanup, and only then is
     * the result present. {@code refused} names the credential that the provider no longer accepts. A reconnect after
     * that answer changes the credential, so this compares it under the row lock and asks the caller to check again.
     */
    @Transactional
    public Optional<Connection> uninstallFromProvider(
            Connection connection, TransitionRequest req, ConnectionGrant refused) {
        if (req.next() != IntegrationState.UNINSTALLED) {
            throw new IllegalArgumentException("Provider removal must transition to UNINSTALLED");
        }
        var ending = new AtomicBoolean();
        Connection ended = apply(
                connection,
                req,
                locked -> {
                    if (!refused.equals(locked.grant())) {
                        throw new OptimisticLockingFailureException(
                                "Connection " + locked.getId() + " changed after the provider refused its credential");
                    }
                    ending.set(true);
                },
                /* fenceOnActiveSyncJob */ false,
                /* retainForTeardown */ false);
        return ending.get() ? Optional.of(ended) : Optional.empty();
    }

    @Override
    @Transactional
    public void record(IntegrationRef ref, String eventType, String correlationId, String detail) {
        connectionRepository
                .findByWorkspaceIdAndKindAndInstanceKey(ref.workspaceId(), ref.kind(), ref.instanceKey())
                .ifPresent(connection -> apply(
                        connection,
                        new TransitionRequest(
                                IntegrationState.UNINSTALLED,
                                eventType,
                                "PROVIDER",
                                ref.kind().name(),
                                correlationId,
                                detail),
                        resourceRegistrations::requestRemoval,
                        /* fenceOnActiveSyncJob */ false,
                        /* retainForTeardown */ false));
    }

    /**
     * {@code retainForTeardown} keeps an UNINSTALLED connection's credential and provider ids for
     * {@link ProviderTeardown}, which removes them at the provider and then here; otherwise they go now.
     *
     * @param beforeLocalTransition runs under the row lock, once it is certain that the state changes
     */
    private Connection apply(
            Connection requested,
            TransitionRequest req,
            @Nullable Consumer<Connection> beforeLocalTransition,
            boolean fenceOnActiveSyncJob,
            boolean retainForTeardown) {
        return apply(requested, req, locked -> {}, beforeLocalTransition, fenceOnActiveSyncJob, retainForTeardown);
    }

    private Connection apply(
            Connection requested,
            TransitionRequest req,
            Consumer<Connection> admit,
            @Nullable Consumer<Connection> beforeLocalTransition,
            boolean fenceOnActiveSyncJob,
            boolean retainForTeardown) {
        // An activation registers the connection's namespace, which waits for the copy fence. The fence comes before
        // the identity coordination and the connection row (ProviderSyncLocks).
        if (req.next() == IntegrationState.ACTIVE) sourceNamespaces.holdBeforeConnection();
        // For a persisted argument the row transitioned below is the one re-read under the
        // lifecycle
        // lock, never the caller's possibly-stale instance.
        var credential = resourceRepairs.retainedCredential(requested);
        var requestedRef = ProviderResourceRepairs.ref(requested);
        long workspaceId = requestedRef.workspaceId();
        var identities = new ArrayList<>(resourceRepairs.resources(requestedRef, requested.getConfig(), credential));
        if (req.next() == IntegrationState.ACTIVE) {
            ConnectionConfig next = requested.getConfig();
            if (requested.getState() != IntegrationState.ACTIVE) {
                if (next instanceof ConnectionConfig.GitLabConfig gitlab) next = gitlab.withGitlabWebhookId(null);
                else if (next instanceof ConnectionConfig.OutlineConfig outline)
                    next = outline.withWebhookSubscription(null, null);
            }
            identities.addAll(resourceRepairs.resources(requestedRef, next, credential));
            resourceRepairs.requireAdoptableChange(requested, next, credential);
        } else if (beforeLocalTransition != null) {
            resourceRepairs.coordinateErasure(workspaceId, identities);
        } else {
            resourceRepairs.coordinate(identities);
        }
        Connection connection = requested;
        if (requested.getId() != null) {
            long connectionId = requested.getId();
            connectionRepository.acquireLifecycleLock(connectionId, workspaceId);
            connectionRepository.lockBindingGuard(connectionId, workspaceId);
            Long persistedVersion = connectionRepository
                    .findLifecycleVersion(connectionId, workspaceId)
                    .orElseThrow();
            connection = connectionRepository
                    .findByIdAndWorkspaceId(connectionId, workspaceId)
                    .orElseThrow(() -> new EntityNotFoundException("Connection", connectionId));
            if (!Objects.equals(connection.getVersion(), persistedVersion)) {
                Objects.requireNonNull(entityManager).refresh(connection);
            }
            // Before the comparison of provider resources: a reconnect changes those too, and the caller then has to
            // read the connection again, not send the same request again.
            admit.accept(connection);
            resourceRepairs.requireCoordinated(
                    identities,
                    resourceRepairs.resources(
                            ProviderResourceRepairs.ref(connection),
                            connection.getConfig(),
                            resourceRepairs.retainedCredential(connection)));
        }
        IntegrationState current = connection.getState();
        if (current == req.next()) {
            if (req.next() == IntegrationState.UNINSTALLED && connection.getId() != null) {
                journal.confirmPending(
                        PrivacyJournalKind.CONNECTION_ERASED,
                        Map.of("workspaceId", workspaceId, "connectionId", connection.getId()));
            }
            log.debug("Connection {} already in state {}, no-op", connection.getId(), req.next());
            return connection;
        }
        if (auditRepository.containsEvent(connection.getId(), workspaceId, req.eventType(), req.correlationId())) {
            if (req.next() == IntegrationState.UNINSTALLED && connection.getId() != null) {
                journal.confirmPending(
                        PrivacyJournalKind.CONNECTION_ERASED,
                        Map.of("workspaceId", workspaceId, "connectionId", connection.getId()));
            }
            log.info(
                    "Skipped recorded connection event: connectionId={}, current={}, requested={}, eventType={}, correlationId={}",
                    connection.getId(),
                    current,
                    req.next(),
                    req.eventType(),
                    req.correlationId());
            return connection;
        }
        connection.requireTransitionTo(req.next(), req.eventType());
        if (fenceOnActiveSyncJob) {
            // The state guard passes before cancellation or erasure can write anything.
            long connectionId = connection.getId();
            activeSyncJobs.requestCancelForTeardown(workspaceId, connectionId).ifPresent(activeJobId -> {
                throw new ConnectionBusyException(connectionId, activeJobId);
            });
        }
        if (req.next() == IntegrationState.ACTIVE) {
            connection.detachProviderWebhook();
            sourceNamespaces.ensure(connection.getKind(), connection.getConfig());
        }
        if (beforeLocalTransition != null) {
            beforeLocalTransition.accept(connection);
        }
        ConnectionAudit audit = new ConnectionAudit(
                connection,
                req.eventType(),
                current,
                req.next(),
                req.actorKind(),
                req.actorRef(),
                req.correlationId(),
                req.detail());
        audit.setActorAccountId(req.actorAccountId());
        auditRepository.save(audit);
        if (req.next() == IntegrationState.UNINSTALLED && retainForTeardown) {
            resourceRegistrations.requestRemoval(connection);
        }
        connection.transitionTo(req.next(), req.eventType(), req.detail());
        Instant now = clock.instant();
        if (req.next() == IntegrationState.UNINSTALLED) {
            if (retainForTeardown) {
                connection.requestProviderTeardown(now);
                connection.markProviderRepairCaptured();
            } else {
                connection.releaseProviderFootprint(credentialConverter);
            }
        }
        if (req.next() == IntegrationState.ACTIVE) connection.finishProviderCredentialRetention();
        Connection saved = connectionRepository.save(connection);
        if (req.next() == IntegrationState.UNINSTALLED && retainForTeardown) {
            eventPublisher.publishEvent(new ProviderTeardownRequested(
                    Objects.requireNonNull(saved.getId()), workspaceId, saved.getCredentialsGeneration()));
        }
        lifecycleEffects.publishLifecycleEvent(saved, current, req.next());
        return saved;
    }

    /**
     * Parameter object for {@link #transition}. A correlation identifies one event for the stored connection,
     * across reconnects. Null is one identity too, as the audit index requires. A new event must use a distinct
     * non-null delivery or request ID; reconnect never makes an old delivery new again.
     */
    public record TransitionRequest(
            IntegrationState next,
            String eventType,
            String actorKind,
            @Nullable String actorRef,
            @Nullable String correlationId,
            @Nullable String detail,
            @Nullable Long actorAccountId) {
        public TransitionRequest {
            if (("ADMIN".equals(actorKind) || "USER".equals(actorKind)) && actorRef != null)
                throw new IllegalArgumentException("Personal actors require a typed account reference");
        }

        /** Provider and system events have no account actor. */
        public TransitionRequest(
                IntegrationState next,
                String eventType,
                String actorKind,
                @Nullable String actorRef,
                @Nullable String correlationId,
                @Nullable String detail) {
            this(next, eventType, actorKind, actorRef, correlationId, detail, null);
        }

        public static TransitionRequest byAccount(
                IntegrationState next,
                String eventType,
                String actorKind,
                @Nullable Long accountId,
                @Nullable String correlationId,
                @Nullable String detail) {
            return new TransitionRequest(next, eventType, actorKind, null, correlationId, detail, accountId);
        }
    }
}
