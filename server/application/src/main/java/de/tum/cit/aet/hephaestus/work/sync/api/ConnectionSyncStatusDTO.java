package de.tum.cit.aet.hephaestus.work.sync.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "Unified sync-observability status for one connection")
public record ConnectionSyncStatusDTO(
        @NonNull @Schema(description = "Connection id") Long connectionId,
        @NonNull @Schema(description = "Integration kind") IntegrationKind kind,

        @NonNull @Schema(description = "Raw connection lifecycle state")
        ConnectionState connectionState,

        @NonNull @Schema(description = "Derived health") ConnectionHealth health,

        @Schema(description = "Most recent successful job's finish time") @Nullable
        Instant lastSuccessfulSyncAt,

        @NonNull @Schema(description = "How old lastSuccessfulSyncAt is, measured against the schedule")
        SyncFreshness freshness,

        @Schema(description = "Currently PENDING/RUNNING job, if any") @Nullable
        SyncJobDTO activeJob,

        @Schema(description = "Most recently finished job, if any") @Nullable
        SyncJobDTO lastJob,

        @Schema(description = "When the next periodic reconciliation is expected") @Nullable
        Instant nextScheduledSyncAt,

        @Schema(description = "Whether the vendor webhook registration is present; null if not applicable/unknown")
        @Nullable
        Boolean webhookRegistered,

        @Schema(description = "When the last inbound webhook/event was processed for this connection, if any") @Nullable
        Instant lastEventProcessedAt,

        @Schema(description = "Current rate-limit budget, if known") @Nullable
        RateLimitSnapshotDTO rateLimit,

        @NonNull
        @Schema(
                description = "Whether this kind's runner offers an explicitly triggerable backfill pass. Reflects the "
                        + "vendor capability only — the scheduled-backfill flag does not gate it, so a manual backfill stays "
                        + "available while the automatic cycle is administratively paused.")
        Boolean backfillSupported,

        @Schema(description = "Connection-level backfill rollup, if applicable") @Nullable
        BackfillSummaryDTO backfill,

        @Schema(description = "Resource with the latest successful sync, if known") @Nullable
        SyncResourceStateDTO lastSyncedResource,

        @Schema(description = "Successful syncs per UTC day for the last seven days, including today") @Nullable
        List<SyncDay> successfulDays,

        @NonNull @Schema(description = "Resource-level rollup")
        ResourceCountsDTO resourceCounts) {
    @Schema(name = "SuccessfulSyncDayDTO")
    public record SyncDay(@NonNull Instant day, @NonNull Long amount) {}
}
