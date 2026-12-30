package de.tum.cit.aet.hephaestus.delivery.restore;

import de.tum.cit.aet.hephaestus.accounts.restore.RestoreHold;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKinds;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrier;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Raises the restore barrier over the sends of the backup, and turns silent mode on with it. */
@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
@RequiredArgsConstructor
public class RestoredSendsHold implements RestoreHold {
    private static final Logger log = LoggerFactory.getLogger(RestoredSendsHold.class);

    private final RestoreBarrier barrier;
    private final ActionKinds kinds;

    @Override
    public Duty duty() {
        return Duty.SENDS;
    }

    @Override
    public void holdAfterRestore(Instant restorePoint) {
        var raised = barrier.raiseForRestore(restorePoint, List.copyOf(kinds.adapters()));
        // An operator reads these records as proof of the hold, and another hold can still undo it before the commit.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                raised.ifPresentOrElse(
                        hold -> log.atInfo()
                                .addKeyValue("event.name", "restore.hold.raised")
                                .addKeyValue(
                                        "restore.held_since", hold.heldSince().toString())
                                .addKeyValue("restore.marked", hold.marked())
                                .log("Restore hold raised"),
                        () -> log.atInfo()
                                .addKeyValue("event.name", "restore.hold.kept")
                                .log("Restore hold for this recovery point kept"));
            }
        });
    }
}
