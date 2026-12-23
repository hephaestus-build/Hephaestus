package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.connection.WebhookRegistrar.Outcome;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSetup;
import de.tum.cit.aet.hephaestus.platform.egress.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.platform.egress.ProviderChangesQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import java.time.Duration;
import java.util.List;
import java.util.function.LongConsumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * When the webhooks of a connection are checked: when it starts or gets a new credential, with a growing wait while one is
 * missing or not confirmed, and every 6 hours by reading each one back, because a provider disables a webhook whose
 * deliveries fail too often.
 *
 * <p>A webhook does not wait for the first sync. The receiver stores a delivery for its connection, and the sync reads
 * what a delivery named too early.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Slf4j
public class WebhookSchedule {
    /** A connection that starts again can meet the check of its earlier start. */
    private static final Duration START_WAIT = Duration.ofMinutes(1);

    private final List<WebhookSetup> setups;
    private final WebhookRegistrar registrar;
    private final ActiveWorkspaceIds workspaces;
    private final ProviderChangesQuery providerChanges;
    private final InstanceWebhooks instanceWebhooks;

    @Async
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onActivated(ConnectionLifecycleEvent.Activated event) {
        for (WebhookSetup setup : setups) {
            if (setup.kind() != event.kind() || !setup.isConfigured() || !providerChanges.providerChangesAllowed()) {
                continue;
            }
            // Nobody waits for this thread. The next run registers what is still missing.
            guarded(setup, event.workspaceId(), workspaceId -> check(workspaceId, setup, false, START_WAIT));
        }
    }

    /**
     * A new credential can end what kept a webhook from its registration, or what kept the stored one from showing the
     * address of this instance. If this check is lost, {@link #registerMissing} does it.
     */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void onCredentialsReplaced(ConnectionCredentialsReplacedEvent event) {
        boolean undecided = instanceWebhooks.isUndecided();
        if (!undecided && !providerChanges.providerChangesAllowed()) return;
        for (WebhookSetup setup : setups) {
            if (setup.kind() != event.kind() || !setup.isConfigured()) continue;
            try {
                if (undecided || registrar.isDueAgain(event.workspaceId(), setup))
                    check(event.workspaceId(), setup, undecided, START_WAIT);
            } catch (RuntimeException failure) {
                logFailure(setup, event.workspaceId(), failure);
            }
        }
    }

    /**
     * Registers what is missing: after a failed registration, a new routing key, or a change of the monitored projects.
     * It asks a provider only about a connection whose check is due. While no public address is stored, it asks about
     * each connection, because the first webhook that a provider reports decides the address ({@link InstanceWebhooks}).
     * The first run comes after the first wait that {@link #readBack} can have started.
     */
    @Scheduled(initialDelayString = "PT6M", fixedDelayString = "PT5M")
    @SchedulerLock(name = "connection-webhook-missing", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void registerMissing() {
        boolean undecided = instanceWebhooks.isUndecided();
        boolean allowed = providerChanges.providerChangesAllowed();
        for (WebhookSetup setup : setups) {
            forEachWorkspace(setup, workspaceId -> {
                if (undecided || (allowed && registrar.isDue(workspaceId, setup))) {
                    check(workspaceId, setup, undecided, Duration.ZERO);
                }
            });
        }
    }

    /**
     * Reads every stored webhook back and replaces one that was deleted or disabled at the provider. It also asks again
     * for each webhook that the provider refused.
     *
     * <p>The first run after a start replaces the webhooks that this version does not accept. In a rolling update, a server
     * of the version before refuses the new ones for as long as it still receives. The short wait makes that time shorter,
     * but it does not wait for the end of that server. The next scheduled sync reads what was refused.
     */
    @Scheduled(initialDelayString = "PT30S", fixedDelayString = "PT6H")
    @SchedulerLock(name = "connection-webhook-check", lockAtMostFor = "PT1H", lockAtLeastFor = "PT5M")
    public void readBack() {
        for (WebhookSetup setup : setups) {
            forEachWorkspace(setup, workspaceId -> check(workspaceId, setup, true, Duration.ZERO));
        }
    }

    /** The registrar finds the connection. It asks nothing about a workspace that has none of this kind. */
    private void forEachWorkspace(WebhookSetup setup, LongConsumer check) {
        if (!setup.isConfigured()) return;
        for (long workspaceId : workspaces.activeWorkspaceIds()) guarded(setup, workspaceId, check);
    }

    /** The failure of one connection does not stop the others. */
    private static void guarded(WebhookSetup setup, long workspaceId, LongConsumer check) {
        try {
            check.accept(workspaceId);
        } catch (RuntimeException failure) {
            logFailure(setup, workspaceId, failure);
        }
    }

    private static void logFailure(WebhookSetup setup, long workspaceId, RuntimeException failure) {
        log.warn(
                "Webhook check failed: workspaceId={}, kind={}, failure={}",
                workspaceId,
                setup.kind(),
                failure.getClass().getSimpleName());
    }

    private Outcome check(long workspaceId, WebhookSetup setup, boolean readBack, Duration wait) {
        Outcome outcome = registrar.check(workspaceId, setup, readBack, wait);
        // The first token check of a new connection runs at the same time. Its result changes the connection, and a
        // webhook that was created before that change is not kept.
        if (outcome == Outcome.SUPERSEDED) outcome = registrar.check(workspaceId, setup, readBack, wait);
        if (outcome != Outcome.COMPLETE && outcome != Outcome.NOT_USABLE) {
            log.warn("Webhooks not complete: workspaceId={}, kind={}, outcome={}", workspaceId, setup.kind(), outcome);
        }
        return outcome;
    }
}
