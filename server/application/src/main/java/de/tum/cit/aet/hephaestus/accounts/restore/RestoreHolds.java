package de.tum.cit.aet.hephaestus.accounts.restore;

import de.tum.cit.aet.hephaestus.accounts.restore.RestoreHold.Duty;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationWork;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import java.util.Arrays;
import java.util.List;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * PersonDataRecovery runs at the first phase and refuses to run with background work enabled. Thus the recovery
 * server never schedules ActionExecutor.runDue. One transaction calls the hold of each {@link Duty}. It commits before
 * readiness, so the first scheduled claim on the normal server sees every hold.
 */
@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
public final class RestoreHolds implements SmartLifecycle {
    private final DatabaseRestoreRepository restores;
    private final List<RestoreHold> holds;
    private final TransactionTemplate transactions;
    private boolean running;

    RestoreHolds(DatabaseRestoreRepository restores, List<RestoreHold> holds, TransactionTemplate transactions) {
        this.restores = restores;
        this.holds = Arrays.stream(Duty.values()).map(duty -> only(duty, holds)).toList();
        this.transactions = transactions;
    }

    private static RestoreHold only(Duty duty, List<RestoreHold> holds) {
        var found = holds.stream().filter(hold -> hold.duty() == duty).toList();
        if (found.size() != 1) {
            throw new IllegalStateException(
                    "The restore hold of " + duty + " needs one implementation, and has " + found.size());
        }
        return found.getFirst();
    }

    @Override
    public int getPhase() {
        return Integer.MIN_VALUE + 100;
    }

    @Override
    public void start() {
        if (OrganizationContext.current().isPresent()) engage();
        else InstallationWork.bind().run(this::engage);
        running = true;
    }

    private void engage() {
        transactions.executeWithoutResult(status -> {
            var restore = restores.findLast()
                    .orElseThrow(() -> new IllegalStateException("Recovery did not record the restore point"));
            holds.forEach(hold -> hold.holdAfterRestore(restore.restorePoint()));
        });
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
