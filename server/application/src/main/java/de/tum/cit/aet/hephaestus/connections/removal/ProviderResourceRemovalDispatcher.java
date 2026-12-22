package de.tum.cit.aet.hephaestus.connections.removal;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCredentialsReplacedEvent;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionMetricNames;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderChangesQuery;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Discovery;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Removal;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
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
@WorkspaceAgnostic("Reconciles immutable provider targets; credentials require a surviving scoped owner")
public class ProviderResourceRemovalDispatcher {
    private static final Logger log = LoggerFactory.getLogger(ProviderResourceRemovalDispatcher.class);
    private final ProviderResourceOperationRepository operations;
    private final ProviderResourceOperationOwnerRepository references;
    private final ConnectionResources resources;
    private final ProviderResourceOperations coordination;
    private final ProviderResourceRegistrations registrations;
    private final ProviderChangesQuery providerChanges;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final MeterRegistry metrics;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ProviderResourceRemovalDispatcher(
            ProviderResourceOperationRepository operations,
            ProviderResourceOperationOwnerRepository references,
            ConnectionResources resources,
            ProviderResourceOperations coordination,
            ProviderResourceRegistrations registrations,
            ProviderChangesQuery providerChanges,
            PlatformTransactionManager transactionManager,
            Clock clock,
            MeterRegistry metrics) {
        this.operations = operations;
        this.references = references;
        this.resources = resources;
        this.coordination = coordination;
        this.registrations = registrations;
        this.providerChanges = providerChanges;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.metrics = metrics;
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ProviderResourceRemovalRequested requested) {
        dispatch(requested.operationId());
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ConnectionCredentialsReplacedEvent replaced) {
        for (UUID id : coordination.retryWithRestoredAuthorization(replaced.workspaceId(), replaced.connectionId())) {
            dispatch(id);
        }
    }

    public void dispatch(UUID operationId) {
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
                        attempt.credential(),
                        () -> Boolean.TRUE.equals(
                                transactions.execute(status -> permitDispatch(operationId, attempt)))))
                .orElse(Removal.NEEDS_AUTHORIZATION);
        transactions.executeWithoutResult(status -> finish(attempt, operationId, outcome));
        count(attempt, outcome.name().toLowerCase(Locale.ROOT));
    }

    private void discover(UUID operationId, Attempt attempt) {
        Discovery discovery = coordination
                .adapter(attempt.resource().kind())
                .map(adapter -> adapter.discoverRegistration(attempt.resource(), attempt.credential()))
                .orElseGet(Discovery.NotAuthorized::new);
        switch (discovery) {
            case Discovery.Found found -> registrations.recordDiscovered(operationId, found.resources());
            case Discovery.NotAuthorized _ -> {
                transactions.executeWithoutResult(status -> finish(attempt, operationId, Removal.NEEDS_AUTHORIZATION));
                count(attempt, "needs_authorization");
            }
            case Discovery.Unconfirmed _ -> {
                transactions.executeWithoutResult(
                        status -> finish(attempt, operationId, Removal.AWAITING_CONFIRMATION));
                count(attempt, "discovery_unconfirmed");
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
                .addKeyValue("event.name", "integration.provider_repair.failed")
                .addKeyValue("provider_repair.id", operationId)
                .addKeyValue("provider_repair.attempt", attempt.epoch())
                .addKeyValue("integration.kind", attempt.resource().kind())
                .addKeyValue(
                        "error.type",
                        NestedExceptionUtils.getMostSpecificCause(fault)
                                .getClass()
                                .getName())
                .log("Hephaestus could not process a provider removal; it tries again later");
        count(attempt, "internal_error");
        transactions.executeWithoutResult(status -> {
            ProviderResourceOperation operation = attempted(attempt, operationId);
            if (operation == null) return;
            // After the dispatch permit the request can have reached the provider. The outcome of a registration is
            // open since its creation, whatever fails here.
            boolean unknownOutcome = operation.getState() == ProviderResourceOperation.State.DISPATCHING
                    || attempt.resource().type() == ResourceType.REGISTRATION;
            operation.transition(
                    unknownOutcome
                            ? ProviderResourceOperation.State.AWAITING_CONFIRMATION
                            : ProviderResourceOperation.State.PENDING,
                    clock.instant());
        });
    }

    private void count(Attempt attempt, String outcome) {
        metrics.counter(
                        ConnectionMetricNames.INTEGRATION_PROVIDER_REMOVAL_ATTEMPTS,
                        "kind",
                        attempt.resource().kind().path(),
                        "outcome",
                        outcome)
                .increment();
    }

    private @Nullable Attempt claim(UUID id) {
        // A removal writes to the provider across transactions, so it does not start during a migration.
        if (!operations.maintenanceBarrierLifted()) return null;
        ProviderResourceOperation operation = operations.findById(id).orElse(null);
        if (operation == null) return null;
        // The row stays due, so the first run after an instance admin confirms the public address claims it. A
        // registration only reads at the provider, and each removal that it finds has its own claim.
        if (operation.resource().type() != ResourceType.REGISTRATION && !providerChanges.providerChangesAllowed())
            return null;
        coordination.coordinate(List.of(operation.resource()));
        Objects.requireNonNull(entityManager).clear();
        operation = operations.findById(id).orElse(null);
        if (operation == null
                || operation.getNextAttemptAt().isAfter(clock.instant())
                || operation.getState() == ProviderResourceOperation.State.CONFIRMATION_REQUIRED) return null;
        CredentialBundle credential = removalCredential(operation.resource(), references.findByOperation_Id(id));
        operation.transition(ProviderResourceOperation.State.CHECKING, clock.instant());
        return new Attempt(operation.resource(), credential, operation.getAttemptEpoch());
    }

    private @Nullable CredentialBundle removalCredential(Resource target, List<ProviderResourceOperationOwner> owners) {
        return owners.stream()
                .map(ProviderResourceOperationOwner::getConnection)
                .flatMap(owner -> resources
                        .held(target.kind())
                        .removalCredential(
                                target,
                                owner.getConfig(),
                                () -> Optional.ofNullable(resources.retainedCredential(owner)))
                        .stream())
                .findFirst()
                .orElse(null);
    }

    private boolean permitDispatch(UUID id, Attempt attempt) {
        coordination.coordinate(List.of(attempt.resource()));
        ProviderResourceOperation operation = operations.findById(id).orElse(null);
        if (operation == null
                || operation.getAttemptEpoch() != attempt.epoch()
                || operation.getState() != ProviderResourceOperation.State.CHECKING) return false;
        // The last look, after the wait for the identity lock: a hold that commits after the claim stops the request.
        if (!providerChanges.providerChangesAllowed()) {
            operation.withdrawClaim(clock.instant());
            return false;
        }
        operation.transition(ProviderResourceOperation.State.DISPATCHING, clock.instant());
        return true;
    }

    /** The removal under its identity lock, or null when a release or a later attempt ended {@code attempt}. */
    private @Nullable ProviderResourceOperation attempted(Attempt attempt, UUID id) {
        coordination.coordinate(List.of(attempt.resource()));
        ProviderResourceOperation operation = operations.findById(id).orElse(null);
        if (operation == null
                || operation.getAttemptEpoch() != attempt.epoch()
                || (operation.getState() != ProviderResourceOperation.State.CHECKING
                        && operation.getState() != ProviderResourceOperation.State.DISPATCHING)) return null;
        return operation;
    }

    private void finish(Attempt attempt, UUID id, Removal outcome) {
        Resource resource = attempt.resource();
        ProviderResourceOperation operation = attempted(attempt, id);
        if (operation == null) return;
        boolean verified = outcome == Removal.VERIFIED_ABSENT || outcome == Removal.DIFFERENT_OWNER;
        boolean terminal = outcome == Removal.TERMINAL_SUCCESS;
        if (verified || terminal) registrations.clearCompletedHook(id, resource);
        if ((verified && operation.getRemovalAttempts() == 0) || (terminal && operation.getRemovalAttempts() == 1)) {
            // A token removal must not leave its related bot-user guard silently released.
            for (ProviderResourceOperationOwner ref : references.findByOperation_Id(id)) references.delete(ref);
            operations.delete(operation);
            return;
        }
        ProviderResourceOperation.State next = (verified || terminal || outcome == Removal.ADMIN_CONFIRMATION)
                ? ProviderResourceOperation.State.CONFIRMATION_REQUIRED
                : (outcome == Removal.NEEDS_AUTHORIZATION
                        ? ProviderResourceOperation.State.NEEDS_AUTHORIZATION
                        : ProviderResourceOperation.State.AWAITING_CONFIRMATION);
        operation.transition(next, clock.instant());
        log.info(
                "Provider resource operation remains unresolved: operationId={}, kind={}, outcome={}",
                id,
                resource.kind(),
                outcome);
    }

    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    @SchedulerLock(name = "provider-resource-removal", lockAtMostFor = "PT30M", lockAtLeastFor = "PT10S")
    public void reconcile() {
        for (ProviderResourceOperation operation :
                operations.findFirst100ByStateNotAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAsc(
                        ProviderResourceOperation.State.CONFIRMATION_REQUIRED, clock.instant())) {
            dispatch(operation.getId());
        }
    }

    private record Attempt(Resource resource, @Nullable CredentialBundle credential, long epoch) {
        @Override
        public String toString() {
            return "Attempt[kind=" + resource.kind() + "]";
        }
    }
}
