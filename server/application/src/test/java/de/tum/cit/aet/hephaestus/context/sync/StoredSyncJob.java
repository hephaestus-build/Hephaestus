package de.tum.cit.aet.hephaestus.context.sync;

import java.util.Objects;
import java.util.function.Consumer;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs one test body under a real stored claim, without starting the other jobs in the queue. */
public record StoredSyncJob(SyncRequests requests, SyncJobService jobs, TransactionTemplate transactions) {
    public void run(SyncJobRequest request, Consumer<SyncJobHandle> body) {
        var job = requests.request(request, null).orElseThrow();
        var claim = transactions.execute(status -> {
            var source = requests.holdActiveSource(request.workspaceId(), request.connectionId());
            requests.refuseWhilePaused(request.workspaceId(), request.connectionId());
            return jobs.claim(job.getWorkspaceId(), job.getId(), source.generation());
        });
        jobs.runClaimed(Objects.requireNonNull(claim), body);
    }
}
