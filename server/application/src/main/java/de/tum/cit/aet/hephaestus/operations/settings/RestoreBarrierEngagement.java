package de.tum.cit.aet.hephaestus.operations.settings;

import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrier;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * PersonDataRecovery runs at the first phase and refuses to run with background work enabled. Thus the recovery
 * server never schedules ActionExecutor.runDue. Both holds commit before readiness, so the first scheduled claim
 * on the normal server sees the restored actions marked for checks.
 */
@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
@RequiredArgsConstructor
public final class RestoreBarrierEngagement implements SmartLifecycle {
    private final InstanceSettingsService settings;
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
        transactions.executeWithoutResult(status -> {
            var instance = settings.get();
            var restorePoint =
                    Objects.requireNonNull(instance.getRestorePoint(), "Recovery did not record the restore point");
            barrier.raiseForRestore(restorePoint, adapters);
            if (!instance.isSilentModeEngaged()) settings.updateSilentMode(true, "Database restore", null, null);
        });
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
