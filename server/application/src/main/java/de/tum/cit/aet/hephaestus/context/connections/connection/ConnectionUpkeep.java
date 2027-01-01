package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.WebhookRegistrar.Outcome;
import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenRenewal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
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
 * When Connection looks after what a connection needs at its provider: when it starts or gets a new credential, every 5
 * minutes for what is due, and every 6 hours for everything, because a token ends and a provider disables a webhook
 * whose deliveries fail too often. At a start and in each run, the token comes first. Its check changes the connection, and a
 * webhook that was created before such a change is not kept.
 *
 * <p>Nothing here waits for a sync. The receiver stores a delivery for its connection, and the first sync reads what a
 * delivery named too early.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Slf4j
public class ConnectionUpkeep {
    /** A connection that starts again can meet the check of its earlier start. */
    private static final Duration START_WAIT = Duration.ofMinutes(1);

    private final List<TokenRenewal> renewals;
    private final List<WebhookSetup> setups;
    private final TokenRenewer tokens;
    private final SharedTokens sharedTokens;
    private final WebhookRegistrar registrar;
    private final ConnectionProblemService problems;
    private final SyncConnections connections;
    private final Workspaces workspaces;
    private final InstanceWebhooks instanceWebhooks;

    boolean refreshExpired(long workspaceId, ConnectionFencingToken grant, Instant expiresAt) {
        return renewals.stream()
                .filter(renewal -> renewal.kind().equals(grant.kind()))
                .findFirst()
                .map(renewal -> tokens.refreshExpired(workspaceId, grant, renewal, expiresAt))
                .orElse(false);
    }

    /** Nobody waits for this thread. The next run does what is still missing. */
    @Async
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onActivated(ConnectionLifecycleEvent.Activated event) {
        long connectionId = event.connectionId();
        for (TokenRenewal renewal : renewals) {
            if (!renewal.kind().equals(event.kind())) continue;
            guarded(event.kind(), event.workspaceId(), workspaceId -> tokens.check(workspaceId, connectionId, renewal));
        }
        for (WebhookSetup setup : setups) {
            if (!setup.kind().equals(event.kind())
                    || !setup.isConfigured()
                    || !instanceWebhooks.providerChangesAllowed()) {
                continue;
            }
            guarded(
                    event.kind(),
                    event.workspaceId(),
                    workspaceId -> check(workspaceId, connectionId, setup, false, START_WAIT));
        }
    }

    /**
     * A new credential can end what kept a webhook from its registration, or what kept the stored one from showing the
     * address of this instance. It can also allow one webhook for the whole account in place of the webhooks of its
     * projects. If this check is lost, {@link #checkMissing} does it, but only the next new credential asks for that one
     * webhook again.
     *
     * <p>If the old credential stopped the syncs, one sync reads what was missed. It starts after this check, because a
     * change before the new webhook delivers reaches only a sync. A webhook that is confirmed later ends a gap of its
     * own.
     */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void onCredentialsReplaced(ConnectionCredentialsReplacedEvent event) {
        OrganizationJobs.workspace(event.workspaceId()).run(() -> recheck(event));
    }

    private void recheck(ConnectionCredentialsReplacedEvent event) {
        // The provider gets no request of a suspended workspace, so no sync can run there.
        boolean syncFollows = event.endedProblem() != null
                && workspaces
                        .find(event.workspaceId())
                        .filter(WorkspaceFacts::active)
                        .isPresent();
        checkWebhooks(event, syncFollows);
        if (syncFollows) problems.reportRestoredAccess(event);
    }

    private void checkWebhooks(ConnectionCredentialsReplacedEvent event, boolean syncFollows) {
        boolean undecided = instanceWebhooks.isUndecided();
        if (!undecided && !instanceWebhooks.providerChangesAllowed()) return;
        long workspaceId = event.workspaceId();
        try {
            for (WebhookSetup setup : setups) {
                if (setup.kind().equals(event.kind())
                        && setup.isConfigured()
                        && (undecided || registrar.isDueAgain(workspaceId, event.connectionId(), setup))) {
                    warnUnlessComplete(
                            workspaceId,
                            setup,
                            registrar.checkAfterNewCredential(
                                    workspaceId, event.connectionId(), setup, undecided, START_WAIT, syncFollows));
                }
            }
        } catch (RuntimeException failure) {
            logFailure(event.kind(), workspaceId, failure);
        }
    }

    /**
     * Looks at a token that was refused or never looked at. Then it registers what is missing: after a failed
     * registration, a new signing key, or a change of the monitored projects. It asks a provider only about a
     * connection whose check is due. While no public address is stored, it asks about the webhooks of each connection,
     * because the first webhook that a provider reports decides the address ({@link InstanceWebhooks}). The first run
     * comes after the first wait that {@link #checkAll} can have started.
     */
    @OrganizationJob
    @Scheduled(initialDelayString = "PT6M", fixedDelayString = "PT5M")
    @SchedulerLock(name = "connection-upkeep-missing", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void checkMissing() {
        for (TokenRenewal renewal : renewals) {
            forEachConnection(renewal.kind(), (workspaceId, connectionId) -> {
                if (tokens.isDue(workspaceId, connectionId, renewal)) tokens.check(workspaceId, connectionId, renewal);
            });
        }
        boolean undecided = instanceWebhooks.isUndecided();
        boolean allowed = instanceWebhooks.providerChangesAllowed();
        for (WebhookSetup setup : setups) {
            if (!setup.isConfigured()) continue;
            forEachConnection(setup.kind(), (workspaceId, connectionId) -> {
                if (undecided || (allowed && registrar.isDue(workspaceId, connectionId, setup))) {
                    check(workspaceId, connectionId, setup, undecided, Duration.ZERO);
                }
            });
        }
    }

    /**
     * Looks at every token and renews the ones that end soon. Then it reads every stored webhook back, replaces one that
     * was deleted or disabled at the provider, and asks again for each webhook that the provider refused.
     *
     * <p>The first run after a start replaces the webhooks that this version does not accept. In a rolling update, a server
     * of the version before refuses the new ones for as long as it still receives. The short wait makes that time shorter,
     * but it does not wait for the end of that server. The next scheduled sync reads what was refused.
     */
    @OrganizationJob
    @Scheduled(initialDelayString = "PT30S", fixedDelayString = "PT6H")
    @SchedulerLock(name = "connection-upkeep-all", lockAtMostFor = "PT2H", lockAtLeastFor = "PT5M")
    public void checkAll() {
        for (TokenRenewal renewal : renewals) {
            compare(renewal.kind());
            forEachConnection(
                    renewal.kind(), (workspaceId, connectionId) -> tokens.check(workspaceId, connectionId, renewal));
        }
        for (WebhookSetup setup : setups) {
            if (!setup.isConfigured()) continue;
            forEachConnection(
                    setup.kind(),
                    (workspaceId, connectionId) -> check(workspaceId, connectionId, setup, true, Duration.ZERO));
        }
    }

    /** After an upgrade nothing names the stored tokens yet, so two workspaces that share one learn it here. */
    private void compare(IntegrationKind kind) {
        try {
            sharedTokens.compare(kind);
        } catch (RuntimeException failure) {
            log.warn(
                    "Comparison of the tokens failed: kind={}, error={}",
                    kind,
                    failure.getClass().getSimpleName());
        }
    }

    /**
     * A suspended or purged workspace keeps its connections, but it must not call the provider.
     */
    private void forEachConnection(IntegrationKind kind, BiConsumer<Long, Long> check) {
        for (var connection : connections.findActive(Set.of(kind))) {
            guarded(kind, connection.workspaceId(), id -> {
                if (workspaces.find(id).filter(WorkspaceFacts::active).isPresent())
                    check.accept(id, connection.connectionId());
            });
        }
    }

    /** The failure of one connection does not stop the others. */
    private static void guarded(IntegrationKind kind, long workspaceId, LongConsumer check) {
        try {
            OrganizationJobs.workspace(workspaceId).run(() -> check.accept(workspaceId));
        } catch (RuntimeException failure) {
            logFailure(kind, workspaceId, failure);
        }
    }

    private static void logFailure(IntegrationKind kind, long workspaceId, RuntimeException failure) {
        log.warn(
                "Connection check failed: workspaceId={}, kind={}, failure={}",
                workspaceId,
                kind,
                failure.getClass().getSimpleName());
    }

    private void check(long workspaceId, long connectionId, WebhookSetup setup, boolean readBack, Duration wait) {
        warnUnlessComplete(workspaceId, setup, registrar.check(workspaceId, connectionId, setup, readBack, wait));
    }

    private static void warnUnlessComplete(long workspaceId, WebhookSetup setup, Outcome outcome) {
        if (outcome != Outcome.COMPLETE && outcome != Outcome.NOT_USABLE) {
            log.warn("Webhooks not complete: workspaceId={}, kind={}, outcome={}", workspaceId, setup.kind(), outcome);
        }
    }
}
