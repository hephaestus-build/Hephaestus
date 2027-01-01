package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PurgedWorkspaceObjects;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.TreeSet;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Delete expired or revoked evidence objects across workspaces by their exact addresses")
class ArtifactExpiry implements PurgedWorkspaceObjects {
    private static final int BATCH = 20;
    /** Ends well before the lock does, also when the last batch waits for the bucket. */
    private static final Duration LIMIT = Duration.ofMinutes(4);

    private final Clock clock;
    private final Retention retention;
    private final ArtifactRecords records;
    private final Workspaces spaces;
    private final @Nullable EvidenceObjects objects;
    private final CleanupRuns.Cleanup cleanup;
    private final PersonDataCopyFence fence;

    ArtifactExpiry(
            ArtifactRecords records,
            @Nullable EvidenceObjects objects,
            CleanupRuns runs,
            PersonDataCopyFence fence,
            Workspaces spaces,
            Clock clock,
            Retention retention) {
        this.clock = clock;
        this.retention = retention;
        this.records = records;
        this.objects = objects;
        cleanup = runs.cleanup("artifact_expiry");
        this.fence = fence;
        this.spaces = spaces;
    }

    /** The organization has finished the workspace purges. Only their stored objects can remain. */
    @Override
    public boolean removeRetired() {
        long start = System.nanoTime();
        for (long workspace : spaces.allIds()) {
            int count;
            do {
                if (System.nanoTime() - start >= LIMIT.toNanos()) return false;
                List<ArtifactRecords.Address> batch;
                try (var _ = fence.erase()) {
                    batch = records.due(workspace, BATCH);
                }
                for (var address : batch) remove(address);
                count = batch.size();
            } while (count == BATCH);
        }
        return true;
    }

    private void remove(ArtifactRecords.Address address) {
        if (objects == null) throw new IllegalStateException("Evidence bucket unavailable");
        objects.erase(address.workspaceId(), address.id());
        records.removed(address);
    }

    /** The workspaces take turns, so a large purge in one of them does not hold up an erasure in another. */
    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(fixedDelay = 60000)
    @SchedulerLock(name = "artifact-expiry", lockAtMostFor = "PT8M", lockAtLeastFor = "PT1S")
    public void sweep() {
        List<Long> active;
        try {
            active = spaces.allIds();
        } catch (RuntimeException failure) {
            cleanup.failed(0);
            throw failure;
        }
        expire(active);
    }

    /** Include tombstones after a workspace has left the directory. */
    void expire(List<Long> active) {
        long start = System.nanoTime();
        int deleted = 0;
        RuntimeException failure = null;
        try {
            // A capture holds admission through its PUT. Wait for it before listing even an erased address.
            var workspaces = new TreeSet<>(active);
            if (objects != null) workspaces.addAll(objects.captureWorkspaces());
            var waiting = new ArrayDeque<>(workspaces);
            while (!waiting.isEmpty() && System.nanoTime() - start < LIMIT.toNanos()) {
                long workspace = waiting.remove();
                List<ArtifactRecords.Address> batch;
                try (var _ = fence.erase()) {
                    records.releaseAbandonedCases(workspace, BATCH);
                    records.releaseSupersededChanges(workspace, BATCH);
                    records.releaseEndedTraces(workspace, retention.traceCutoff(clock.instant()), 500);
                    batch = records.due(workspace, BATCH);
                }
                try {
                    for (var address : batch) {
                        remove(address);
                        deleted++;
                    }
                } catch (RuntimeException unavailable) {
                    // One object that cannot be deleted must not keep the objects of the other workspaces.
                    if (failure == null) failure = unavailable;
                    continue;
                }
                if (batch.size() == BATCH) waiting.add(workspace);
            }
            if (failure == null) {
                cleanup.ended(deleted, waiting.isEmpty());
                return;
            }
        } catch (RuntimeException stopped) {
            failure = stopped;
        }
        cleanup.failed(deleted);
        throw failure;
    }
}
