package de.tum.cit.aet.hephaestus.operations.settings;

import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrier;
import de.tum.cit.aet.hephaestus.platform.egress.RestoredProviderChanges;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * PersonDataRecovery runs at the first phase and refuses to run with background work enabled. Thus the recovery
 * server never schedules ActionExecutor.runDue. The holds commit before readiness, so the first scheduled claim
 * on the normal server sees the restored actions marked for checks. A backup without a public address also holds
 * provider changes, because the first start of the normal server would otherwise tie it to its own address.
 */
@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
@RequiredArgsConstructor
public final class RestoreBarrierEngagement implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(RestoreBarrierEngagement.class);

    private final InstanceSettingsService settings;
    private final RestoredProviderChanges addresses;
    private final RestoreBarrier barrier;
    private final List<ActionAdapter> adapters;
    private final TransactionTemplate transactions;
    private boolean running;

    @Override
    public int getPhase() {
        return Integer.MIN_VALUE + 100;
    }

    @Override
    public void start() {
        var raised = Objects.requireNonNull(transactions.execute(status -> {
            var instance = settings.get();
            var restorePoint =
                    Objects.requireNonNull(instance.getRestorePoint(), "Recovery did not record the restore point");
            var hold = barrier.raiseForRestore(restorePoint, adapters);
            if (!instance.isSilentModeEngaged()) settings.updateSilentMode(true, "Database restore", null, null);
            addresses.holdIfAddressMissing();
            return hold;
        }));
        raised.ifPresentOrElse(
                hold -> log.atInfo()
                        .addKeyValue("event.name", "restore.hold.raised")
                        .addKeyValue("restore.held_since", hold.heldSince().toString())
                        .addKeyValue("restore.marked", hold.marked())
                        .log("Restore hold raised"),
                () -> log.atInfo()
                        .addKeyValue("event.name", "restore.hold.kept")
                        .log("Restore hold for this recovery point kept"));
        running = true;
    }

    @Override
    public void stop() {
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
