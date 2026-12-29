package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Work that waits for a recent repository read, and the outcome that survives a worker change. */
public interface RecentRepositoryReads {
    /** Repositories waiting for a read, and saved warnings from this job when it restarts. */
    List<SyncTarget> waitingRepositories(
            long workspaceId, long connectionId, IntegrationKind kind, @Nullable Instant jobStartedAt);

    /** Store the outcome of a recent repository read together with the time of that read. */
    void finishRecentRead(Long syncTargetId, Instant readAt, @Nullable String error);
}
