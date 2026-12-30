package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Delete expired or revoked evidence objects across workspaces by their exact addresses")
class ArtifactExpiry {
    private final ArtifactRecords records;
    private final @Nullable EvidenceObjects objects;
    private final CleanupRuns.Cleanup cleanup;
    private final PersonDataCopyFence fence;

    ArtifactExpiry(
            ArtifactRecords records, @Nullable EvidenceObjects objects, CleanupRuns runs, PersonDataCopyFence fence) {
        this.records = records;
        this.objects = objects;
        cleanup = runs.cleanup("artifact_expiry");
        this.fence = fence;
    }

    @Scheduled(fixedDelay = 60000)
    @SchedulerLock(name = "artifact-expiry", lockAtMostFor = "PT8M")
    public void sweep() {
        int deleted = 0;
        try {
            // A capture holds admission through its PUT. Wait for it before listing even an erased address.
            List<ArtifactRecords.Address> batch;
            try (var ignored = fence.erase()) {
                batch = records.due();
            }
            for (var address : batch) {
                if (objects == null) throw new IllegalStateException("Evidence bucket unavailable");
                objects.erase(address.workspaceId(), address.id());
                records.removed(address);
                deleted++;
            }
            cleanup.ended(deleted, batch.size() < 20);
        } catch (RuntimeException failure) {
            cleanup.failed(deleted);
            throw failure;
        }
    }
}
