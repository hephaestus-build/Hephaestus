package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncTarget;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Work that waits for a recent repository read, and the outcome that survives a worker change. */
public interface RecentRepositoryReads {
    /** Repositories that need a read, a later sync step or a warning from this job. */
    List<SyncTarget> waitingRepositories(
            long workspaceId, long connectionId, IntegrationKind kind, @Nullable Instant jobStartedAt);

    /** Store the outcome of a recent repository read together with the time of that read. */
    void finishRecentRead(Long syncTargetId, Instant readAt, @Nullable String error);
}
