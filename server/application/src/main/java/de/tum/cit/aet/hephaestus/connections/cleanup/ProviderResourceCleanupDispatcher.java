package de.tum.cit.aet.hephaestus.connections.cleanup;

import de.tum.cit.aet.hephaestus.connections.cleanup.ProviderResourceOperations.Progress;
import de.tum.cit.aet.hephaestus.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResourceAdapter.Discovery;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderResourceAdapter.Removal;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.Assert;

/** The publication is a wake; persisted intent also recovers a lost wake or process crash. */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Reconciles immutable provider targets; an adapter reads the credential of a surviving scoped owner")
public class ProviderResourceCleanupDispatcher {
    private static final Logger log = LoggerFactory.getLogger(ProviderResourceCleanupDispatcher.class);
    /** How often {@link #removeNow} looks at an attempt of another thread. */
    private static final Duration POLL = Duration.ofMillis(100);

    private final ProviderResourceOperationRepository operations;
    private final ProviderResourceOperationOwnerRepository references;
    private final ProviderResourceOperations coordination;
    private final ProviderResourceCleanups cleanups;
    private final InstanceWebhooks providerChanges;
    private final SilentModeQuery silentMode;
    private final PastedTokenHolders tokens;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final ProviderResourceCleanupMetrics metrics;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ProviderResourceCleanupDispatcher(
            ProviderResourceOperationRepository operations,
            ProviderResourceOperationOwnerRepository references,
            ProviderResourceOperations coordination,
            ProviderResourceCleanups cleanups,
            InstanceWebhooks providerChanges,
            SilentModeQuery silentMode,
            PastedTokenHolders tokens,
            PlatformTransactionManager transactionManager,
            Clock clock,
            ProviderResourceCleanupMetrics metrics) {
        this.operations = operations;
        this.references = references;
        this.coordination = coordination;
        this.cleanups = cleanups;
        this.providerChanges = providerChanges;
        this.silentMode = silentMode;
        this.tokens = tokens;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.metrics = metrics;
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ProviderResourceCleanupRequested requested) {
        dispatch(requested.operationId());
    }

    /**
     * Sends the removals of a connection at a provider now, one after another, until {@code deadline}. A removal that
     * the deadline or the provider stops stays recorded with its outcome.
     *
     * <p>The wake of a removal can hold its claim at this moment. The caller erases the credential next, so this waits for
     * the end of that attempt, and then for the token that waited for it.
     */
    public void removeNow(long workspaceId, long connectionId, Instant deadline) {
        List<Progress> before = coordination.progressOf(workspaceId, connectionId);
        while (!before.isEmpty()) {
            for (Progress removal : before) {
                if (!clock.instant().isBefore(deadline)) return;
                dispatch(removal.id());
            }
            List<Progress> after = coordination.progressOf(workspaceId, connectionId);
            if (after.equals(before) && (after.stream().noneMatch(Progress::running) || !pause())) return;
            before = after;
        }
    }

    private static boolean pause() {
        try {
            Thread.sleep(POLL);
            return true;
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    void dispatch(UUID operationId) {
        Assert.state(
                !TransactionSynchronizationManager.isActualTransactionActive(),
                "Provider calls require no active transaction");
        Attempt attempt = transactions.execute(status -> claim(operationId));
        if (attempt == null) return;
        try {
            if (attempt.resource().type() == ResourceType.REGISTRATION) {
                discover(operationId, attempt);
            } else {
                remove(operationId, attempt);
            }
        } catch (RuntimeException fault) {
            recordFault(operationId, attempt, fault);
        }
    }

    private void remove(UUID operationId, Attempt attempt) {
        Removal outcome = coordination
                .adapter(attempt.resource().kind())
                .map(adapter -> adapter.remove(
                        attempt.resource(),
                        attempt.owners(),
                        () -> Boolean.TRUE.equals(
                                transactions.execute(status -> permitDispatch(operationId, attempt)))))
                .orElse(Removal.NEEDS_AUTHORIZATION);
        transactions.executeWithoutResult(status -> finish(attempt, operationId, outcome));
        metrics.ended(attempt.resource().kind(), outcome);
    }

    private void discover(UUID operationId, Attempt attempt) {
        Discovery discovery = coordination
                .adapter(attempt.resource().kind())
                .map(adapter -> adapter.discoverRegistration(attempt.resource(), attempt.owners()))
                .orElseGet(Discovery.NotAuthorized::new);
        switch (discovery) {
            case Discovery.Found found -> cleanups.recordDiscovered(operationId, found.resources());
            case Discovery.NotAuthorized _ -> {
                transactions.executeWithoutResult(status -> finish(attempt, operationId, Removal.NEEDS_AUTHORIZATION));
                metrics.ended(attempt.resource().kind(), Removal.NEEDS_AUTHORIZATION);
            }
            case Discovery.Unconfirmed _ -> {
                transactions.executeWithoutResult(
                        status -> finish(attempt, operationId, Removal.AWAITING_CONFIRMATION));
                metrics.discoveryUnconfirmed(attempt.resource().kind());
            }
        }
    }

    /**
     * Records a fault of Hephaestus. The adapters return what the provider refuses or does not answer, so nobody has to
     * confirm anything at the provider for a removal that was not sent.
     */
    private void recordFault(UUID operationId, Attempt attempt, RuntimeException fault) {
        // The message and the stack can contain a token, a signed URL or a response body.
        log.atWarn()
                .addKeyValue("event.name", "integration.provider_resource_cleanup.failed")
                .addKeyValue("provider_resource_cleanup.id", operationId)
                .addKeyValue("provider_resource_cleanup.attempt", attempt.epoch())
                .addKeyValue("integration.kind", attempt.resource().kind())
                .addKeyValue(
                        "error.type",
                        NestedExceptionUtils.getMostSpecificCause(fault)
                                .getClass()
                                .getName())
                .log("Hephaestus could not process a removal at a provider; it tries again later");
        metrics.failed(attempt.resource().kind());
        transactions.executeWithoutResult(status -> {
            ProviderResourceOperation operation = attempted(attempt, operationId);
            if (operation == null) return;
            // After the dispatch permit the request can have reached the provider. The outcome of a registration is
            // open since its creation, whatever fails here.
            boolean unknownOutcome = operation.getState() == ProviderResourceOperationState.DISPATCHING
                    || attempt.resource().type() == ResourceType.REGISTRATION;
            // A token gets one request. After it, an attempt only asks, so its fault does not undo the earlier outcome.
            boolean onlyAsked = coordination.isPastedToken(attempt.resource()) && operation.getRemovalAttempts() > 0;
            ProviderResourceOperationState next = unknownOutcome
                    ? ProviderResourceOperationState.AWAITING_CONFIRMATION
                    : onlyAsked && attempt.before() == ProviderResourceOperationState.NEEDS_AUTHORIZATION
                            ? ProviderResourceOperationState.NEEDS_AUTHORIZATION
                            : onlyAsked
                                    ? ProviderResourceOperationState.AWAITING_CONFIRMATION
                                    : ProviderResourceOperationState.PENDING;
            operation.transition(next, clock.instant());
        });
    }

    private @Nullable Attempt claim(UUID id) {
        // A removal writes to the provider across transactions, so it does not start during a migration.
        if (!operations.maintenanceBarrierLifted()) return null;
        ProviderResourceOperation operation = operations.findById(id).orElse(null);
        if (operation == null) return null;
        // The row stays due, so the first run after an instance admin confirms the public address claims it. A
        // registration only reads at the provider, and each removal that it finds has its own claim.
        if (coordination.isPastedToken(operation.resource())) {
            var owners = ownersOf(operation);
            // Nothing can end a token that is no longer stored. Its claim then records that a person has to do it.
            if (tokens.isStored(operation.resource(), owners) && mustWait(owners)) return null;
        } else if (operation.resource().type() != ResourceType.REGISTRATION
                && !providerChanges.providerChangesAllowed()) return null;
        coordination.coordinate(List.of(operation.resource()));
        Objects.requireNonNull(entityManager).clear();
        operation = operations.findById(id).orElse(null);
        if (operation == null
                || operation.getNextAttemptAt().isAfter(clock.instant())
                || operation.getState() == ProviderResourceOperationState.CONFIRMATION_REQUIRED) return null;
        var owners = ownersOf(operation);
        var before = operation.getState();
        operation.transition(ProviderResourceOperationState.CHECKING, clock.instant());
        return new Attempt(operation.resource(), owners, operation.getAttemptEpoch(), before);
    }

    private boolean permitDispatch(UUID id, Attempt attempt) {
        coordination.coordinate(List.of(attempt.resource()));
        ProviderResourceOperation operation = operations.findById(id).orElse(null);
        if (operation == null
                || operation.getAttemptEpoch() != attempt.epoch()
                || operation.getState() != ProviderResourceOperationState.CHECKING) return false;
        boolean token = coordination.isPastedToken(attempt.resource());
        // The answer of an earlier request was lost. Only a token that the provider refuses proves that it arrived.
        if (token && operation.getRemovalAttempts() > 0) return false;
        // The last look, after the wait for the identity lock: a hold that commits after the claim stops the request.
        if (token ? mustWait(attempt.owners()) : !providerChanges.providerChangesAllowed()) {
            operation.withdrawClaim(clock.instant());
            return false;
        }
        // Also a server that does not know this removal can have stored the token since the disconnect.
        if (token && tokens.isNeededElsewhere(attempt.resource(), attempt.owners())) {
            operation.transition(ProviderResourceOperationState.NEEDS_AUTHORIZATION, clock.instant());
            return false;
        }
        operation.transition(ProviderResourceOperationState.DISPATCHING, clock.instant());
        return true;
    }

    /**
     * Whether the revocation of a pasted token has to wait. A restored copy of the database holds the tokens of the live
     * server, and silent mode is what stops such a copy. A wait changes no row, so it costs no delay.
     */
    private boolean mustWait(List<WorkspaceConnectionRef> owners) {
        return !providerChanges.providerChangesAllowed()
                || silentMode.isSilentModeEngaged()
                || coordination.webhooksPending(owners);
    }

    private List<WorkspaceConnectionRef> ownersOf(ProviderResourceOperation operation) {
        return references.findByOperation_Id(operation.getId()).stream()
                .map(owner -> new WorkspaceConnectionRef(
                        operation.getKind(), owner.getWorkspaceId(), null, owner.getConnectionId()))
                .toList();
    }

    /** The removal under its identity lock, or null when a release or a later attempt ended {@code attempt}. */
    private @Nullable ProviderResourceOperation attempted(Attempt attempt, UUID id) {
        coordination.coordinate(List.of(attempt.resource()));
        ProviderResourceOperation operation = operations.findById(id).orElse(null);
        if (operation == null
                || operation.getAttemptEpoch() != attempt.epoch()
                || (operation.getState() != ProviderResourceOperationState.CHECKING
                        && operation.getState() != ProviderResourceOperationState.DISPATCHING)) return null;
        return operation;
    }

    private void finish(Attempt attempt, UUID id, Removal outcome) {
        ProviderResource resource = attempt.resource();
        ProviderResourceOperation operation = attempted(attempt, id);
        if (operation == null) return;
        boolean verified = outcome == Removal.VERIFIED_ABSENT || outcome == Removal.DIFFERENT_OWNER;
        boolean terminal = outcome == Removal.TERMINAL_SUCCESS;
        if (outcome == Removal.ENDED
                || (verified && operation.getRemovalAttempts() == 0)
                || (terminal && operation.getRemovalAttempts() == 1)) {
            // A token removal must not leave its related bot-user guard silently released.
            for (ProviderResourceOperationOwner ref : references.findByOperation_Id(id)) references.delete(ref);
            operations.delete(operation);
            coordination.wakeTokens(attempt.owners());
            return;
        }
        ProviderResourceOperationState next = (verified || terminal || outcome == Removal.ADMIN_CONFIRMATION)
                ? ProviderResourceOperationState.CONFIRMATION_REQUIRED
                : (outcome == Removal.NEEDS_AUTHORIZATION
                        ? ProviderResourceOperationState.NEEDS_AUTHORIZATION
                        : ProviderResourceOperationState.AWAITING_CONFIRMATION);
        // An attempt that only asked about the token does not undo an earlier decision about it.
        boolean keepsDecision = coordination.isPastedToken(resource)
                && attempt.before() == ProviderResourceOperationState.NEEDS_AUTHORIZATION
                && operation.getState() == ProviderResourceOperationState.CHECKING
                && next == ProviderResourceOperationState.AWAITING_CONFIRMATION;
        if (keepsDecision) operation.transition(attempt.before(), clock.instant());
        else if (outcome == Removal.LIMITED) operation.limited(clock.instant());
        else operation.transition(next, clock.instant());
        log.info(
                "Provider resource operation remains unresolved: operationId={}, kind={}, outcome={}",
                id,
                resource.kind(),
                outcome);
    }

    @OrganizationJob
    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    @SchedulerLock(name = "provider-resource-cleanup", lockAtMostFor = "PT30M", lockAtLeastFor = "PT10S")
    public void reconcile() {
        for (ProviderResourceOperation operation :
                operations.findFirst100ByStateNotAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAsc(
                        ProviderResourceOperationState.CONFIRMATION_REQUIRED, clock.instant())) {
            dispatch(operation.getId());
        }
    }

    private record Attempt(
            ProviderResource resource,
            List<WorkspaceConnectionRef> owners,
            long epoch,
            ProviderResourceOperationState before) {
        @Override
        public String toString() {
            return "Attempt[kind=" + resource.kind() + "]";
        }
    }
}
