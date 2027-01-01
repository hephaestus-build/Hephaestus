package de.tum.cit.aet.hephaestus.context.connections.contract;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** How far Hephaestus has read the places of some connections. Work implements it, and it calls no provider. */
public interface ConnectionProgress {
    /** An answer for each of these connections, which are all of one workspace. */
    Map<Long, Progress> of(long workspaceId, List<Source> connections);

    /** @param providerAccountId null when the provider names no account of the connection */
    record Source(long connectionId, String kind, @Nullable String providerAccountId) {}

    /** @param lastSuccessfulSyncAt null before the first sync that succeeded */
    record Progress(
            @Nullable Instant lastSuccessfulSyncAt,
            Included included,
            @Nullable ActiveJob activeJob) {}

    /** The repositories, channels or collections. One can be both errored and stale, so the numbers do not add up. */
    record Included(long total, long errored, long pending, long stale) {}

    /** @param startedAt null while the job waits for its first start */
    record ActiveJob(
            long id,
            Work work,
            boolean running,
            @Nullable Instant startedAt,
            @Nullable Integer itemsProcessed,
            @Nullable Integer itemsTotal,
            @Nullable String currentStep) {}

    /** What a job reads. */
    enum Work {
        INITIAL,
        RECONCILIATION,
        BACKFILL
    }
}
