package de.tum.cit.aet.hephaestus.work.sync.api;

import de.tum.cit.aet.hephaestus.work.spi.SyncResourceState;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "One synced resource (repository / channel / collection) — unified read-model row")
public record SyncResourceStateDTO(
        @NonNull @Schema(description = "The integration's own row id")
        Long id,

        @NonNull @Schema(description = "Vendor-side identifier")
        String externalId,

        @NonNull @Schema(description = "Display name") String name,
        @Schema(description = "Resource kind") SyncResourceState.@NonNull Type type,

        @NonNull @Schema(description = "Integration-defined status string")
        String state,

        @Schema(description = "Last successful sync timestamp across all entity classes") @Nullable
        Instant lastSyncedAt,

        @NonNull @Schema(description = "How old lastSyncedAt is, measured against the schedule of the connection")
        SyncFreshness freshness,

        @Schema(description = "Headline mirrored item count — the rollup of `counts`") @Nullable
        Long itemCount,

        @NonNull
        @Schema(
                description =
                        "Per-entity-class breakdown behind itemCount. One entry per class the integration "
                                + "actually mirrors — 6 for an SCM repository, 1 for an Outline collection, none for a Slack channel. "
                                + "Never null; empty when the resource has never synced or the integration withholds its counts.")
        List<SyncResourceCountDTO> counts,

        @Schema(description = "Vendor-reported upstream count, if cheaply available") @Nullable
        Long upstreamCount,

        @Schema(description = "Last sync error, if any") @Nullable
        String lastError,

        @Schema(description = "Per-resource backfill horizon") @Nullable
        Instant backfillCompletedThrough,

        @Schema(description = "Per-resource backfill percent") @Nullable
        Integer backfillPercent) {
    public static SyncResourceStateDTO from(SyncResourceState state, @Nullable Duration interval, Instant now) {
        return new SyncResourceStateDTO(
                state.id(),
                state.externalId(),
                state.name(),
                state.type(),
                state.state(),
                state.lastSyncedAt(),
                SyncFreshness.of(state.lastSyncedAt(), interval, now),
                state.itemCount(),
                state.counts().stream()
                        .map(count -> SyncResourceCountDTO.from(count, interval, now))
                        .toList(),
                state.upstreamCount(),
                state.lastError(),
                state.backfillCompletedThrough(),
                state.backfillPercent());
    }
}
