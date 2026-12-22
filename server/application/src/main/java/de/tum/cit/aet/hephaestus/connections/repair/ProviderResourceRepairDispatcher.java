package de.tum.cit.aet.hephaestus.connections.repair;

import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionCredentialsReplacedEvent;
import de.tum.cit.aet.hephaestus.connections.egress.ProviderChangesQuery;
import de.tum.cit.aet.hephaestus.connections.metrics.ConnectionMetrics;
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

/** The publication is a wake; persisted intent also repairs a lost wake or process crash. */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Reconciles immutable provider targets; credentials require a surviving scoped owner")
public class ProviderResourceRepairDispatcher {
    private static final Logger log = LoggerFactory.getLogger(ProviderResourceRepairDispatcher.class);
    private final ProviderResourceRepairRepository repairs;
    private final ConnectionProviderRepairRepository references;
    private final ConnectionResources resources;
    private final ProviderResourceRepairs coordination;
    private final ProviderResourceRegistrations registrations;
    private final ProviderChangesQuery providerChanges;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final MeterRegistry metrics;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ProviderResourceRepairDispatcher(
            ProviderResourceRepairRepository repairs,
            ConnectionProviderRepairRepository references,
            ConnectionResources resources,
            ProviderResourceRepairs coordination,
            ProviderResourceRegistrations registrations,
            ProviderChangesQuery providerChanges,
            PlatformTransactionManager transactionManager,
            Clock clock,
            MeterRegistry metrics) {
        this.repairs = repairs;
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
    public void on(ProviderResourceRepairRequested requested) {
        dispatch(requested.repairId());
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ConnectionCredentialsReplacedEvent replaced) {
        for (UUID id : coordination.retryWithRestoredAuthorization(replaced.workspaceId(), replaced.connectionId())) {
            dispatch(id);
        }
    }

    public void dispatch(UUID repairId) {
        Assert.state(
                !TransactionSynchronizationManager.isActualTransactionActive(),
                "Provider calls require no active transaction");
        Attempt attempt = transactions.execute(status -> claim(repairId));
        if (attempt == null) return;
        try {
            if (attempt.resource().type() == ResourceType.REGISTRATION) {
                discover(repairId, attempt);
            } else {
                remove(repairId, attempt);
            }
        } catch (RuntimeException fault) {
            recordFault(repairId, attempt, fault);
        }
    }

    private void remove(UUID repairId, Attempt attempt) {
        Removal outcome = coordination
                .adapter(attempt.resource().kind())
                .map(adapter -> adapter.remove(
                        attempt.resource(),
                        attempt.credential(),
                        () -> Boolean.TRUE.equals(transactions.execute(status -> permitDispatch(repairId, attempt)))))
                .orElse(Removal.NEEDS_AUTHORIZATION);
        transactions.executeWithoutResult(status -> finish(attempt, repairId, outcome));
        count(attempt, outcome.name().toLowerCase(Locale.ROOT));
    }

    private void discover(UUID repairId, Attempt attempt) {
        Discovery discovery = coordination
                .adapter(attempt.resource().kind())
                .map(adapter -> adapter.discoverRegistration(attempt.resource(), attempt.credential()))
                .orElseGet(Discovery.NotAuthorized::new);
        switch (discovery) {
            case Discovery.Found found -> registrations.recordDiscovered(repairId, found.resources());
            case Discovery.NotAuthorized _ -> {
                transactions.executeWithoutResult(status -> finish(attempt, repairId, Removal.NEEDS_AUTHORIZATION));
                count(attempt, "needs_authorization");
            }
            case Discovery.Unconfirmed _ -> {
                transactions.executeWithoutResult(status -> finish(attempt, repairId, Removal.AWAITING_CONFIRMATION));
                count(attempt, "discovery_unconfirmed");
            }
        }
    }

    /**
     * Records a fault of Hephaestus. The adapters return what the provider refuses or does not answer, so nobody has to
     * confirm anything at the provider for a removal that was not sent.
     */
    private void recordFault(UUID repairId, Attempt attempt, RuntimeException fault) {
        // The message and the stack can contain a token, a signed URL or a response body.
        log.atWarn()
                .addKeyValue("event.name", "integration.provider_repair.failed")
                .addKeyValue("provider_repair.id", repairId)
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
            ProviderResourceRepair repair = attempted(attempt, repairId);
            if (repair == null) return;
            // After the dispatch permit the request can have reached the provider. The outcome of a registration is
            // open since its creation, whatever fails here.
            boolean unknownOutcome = repair.getState() == ProviderResourceRepair.State.DISPATCHING
                    || attempt.resource().type() == ResourceType.REGISTRATION;
            repair.transition(
                    unknownOutcome
                            ? ProviderResourceRepair.State.AWAITING_CONFIRMATION
                            : ProviderResourceRepair.State.PENDING,
                    clock.instant());
        });
    }

    private void count(Attempt attempt, String outcome) {
        metrics.counter(
                        ConnectionMetrics.INTEGRATION_PROVIDER_REPAIR_ATTEMPTS,
                        "kind",
                        attempt.resource().kind().path(),
                        "outcome",
                        outcome)
                .increment();
    }

    private @Nullable Attempt claim(UUID id) {
        // A removal writes to the provider across transactions, so it does not start during a migration.
        if (!repairs.maintenanceBarrierLifted()) return null;
        ProviderResourceRepair repair = repairs.findById(id).orElse(null);
        if (repair == null) return null;
        // The row stays due, so the first run after an instance admin confirms the public address claims it. A
        // registration only reads at the provider, and each removal that it finds has its own claim.
        if (repair.resource().type() != ResourceType.REGISTRATION && !providerChanges.providerChangesAllowed())
            return null;
        coordination.coordinate(List.of(repair.resource()));
        Objects.requireNonNull(entityManager).clear();
        repair = repairs.findById(id).orElse(null);
        if (repair == null
                || repair.getNextAttemptAt().isAfter(clock.instant())
                || repair.getState() == ProviderResourceRepair.State.CONFIRMATION_REQUIRED) return null;
        CredentialBundle credential = removalCredential(repair.resource(), references.findByRepair_Id(id));
        repair.transition(ProviderResourceRepair.State.CHECKING, clock.instant());
        return new Attempt(repair.resource(), credential, repair.getAttemptEpoch());
    }

    private @Nullable CredentialBundle removalCredential(Resource target, List<ConnectionProviderRepair> owners) {
        return owners.stream()
                .map(ConnectionProviderRepair::getConnection)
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
        ProviderResourceRepair repair = repairs.findById(id).orElse(null);
        if (repair == null
                || repair.getAttemptEpoch() != attempt.epoch()
                || repair.getState() != ProviderResourceRepair.State.CHECKING) return false;
        // The last look, after the wait for the identity lock: a hold that commits after the claim stops the request.
        if (!providerChanges.providerChangesAllowed()) {
            repair.withdrawClaim(clock.instant());
            return false;
        }
        repair.transition(ProviderResourceRepair.State.DISPATCHING, clock.instant());
        return true;
    }

    /** The repair under its identity lock, or null when a release or a later attempt ended {@code attempt}. */
    private @Nullable ProviderResourceRepair attempted(Attempt attempt, UUID id) {
        coordination.coordinate(List.of(attempt.resource()));
        ProviderResourceRepair repair = repairs.findById(id).orElse(null);
        if (repair == null
                || repair.getAttemptEpoch() != attempt.epoch()
                || (repair.getState() != ProviderResourceRepair.State.CHECKING
                        && repair.getState() != ProviderResourceRepair.State.DISPATCHING)) return null;
        return repair;
    }

    private void finish(Attempt attempt, UUID id, Removal outcome) {
        Resource resource = attempt.resource();
        ProviderResourceRepair repair = attempted(attempt, id);
        if (repair == null) return;
        boolean verified = outcome == Removal.VERIFIED_ABSENT || outcome == Removal.DIFFERENT_OWNER;
        boolean terminal = outcome == Removal.TERMINAL_SUCCESS;
        if (verified || terminal) registrations.clearCompletedHook(id, resource);
        if ((verified && repair.getRemovalAttempts() == 0) || (terminal && repair.getRemovalAttempts() == 1)) {
            // A token removal must not leave its related bot-user guard silently released.
            for (ConnectionProviderRepair ref : references.findByRepair_Id(id)) references.delete(ref);
            repairs.delete(repair);
            return;
        }
        ProviderResourceRepair.State next = (verified || terminal || outcome == Removal.ADMIN_CONFIRMATION)
                ? ProviderResourceRepair.State.CONFIRMATION_REQUIRED
                : (outcome == Removal.NEEDS_AUTHORIZATION
                        ? ProviderResourceRepair.State.NEEDS_AUTHORIZATION
                        : ProviderResourceRepair.State.AWAITING_CONFIRMATION);
        repair.transition(next, clock.instant());
        log.info(
                "Provider resource repair remains unresolved: repairId={}, kind={}, outcome={}",
                id,
                resource.kind(),
                outcome);
    }

    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    @SchedulerLock(name = "provider-resource-repair", lockAtMostFor = "PT30M", lockAtLeastFor = "PT10S")
    public void reconcile() {
        for (ProviderResourceRepair repair :
                repairs.findFirst100ByStateNotAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAsc(
                        ProviderResourceRepair.State.CONFIRMATION_REQUIRED, clock.instant())) {
            dispatch(repair.getId());
        }
    }

    private record Attempt(Resource resource, @Nullable CredentialBundle credential, long epoch) {
        @Override
        public String toString() {
            return "Attempt[kind=" + resource.kind() + "]";
        }
    }
}
