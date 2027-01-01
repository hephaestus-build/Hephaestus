package de.tum.cit.aet.hephaestus.context.sync.api;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceCount;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "One entity class mirrored within a resource (issues, pull requests, comments, messages, …)")
public record SyncResourceCountDTO(
        @NonNull
        @Schema(
                description = "Stable machine token for this class",
                example = "pullRequests",
                allowableValues = {
                    "issues",
                    "pullRequests",
                    "issueComments",
                    "reviews",
                    "reviewComments",
                    "commits",
                    "messages",
                    "documents",
                    "files",
                })
        String key,

        @NonNull @Schema(description = "Display name", example = "Pull requests")
        String label,

        @NonNull @Schema(description = "Mirrored row count for this class")
        Long count,

        @Schema(
                description = "When this class was last synced. Null means the integration does not track a "
                        + "per-class watermark — not that the class has never synced.")
        @Nullable
        Instant lastSyncedAt,

        @Schema(description = "How old lastSyncedAt is, measured against the schedule; absent without lastSyncedAt")
        @Nullable
        SyncFreshness freshness) {
    public static SyncResourceCountDTO from(SyncResourceCount count, @Nullable Duration interval, Instant now) {
        Instant synced = count.lastSyncedAt();
        return new SyncResourceCountDTO(
                count.key(),
                count.label(),
                count.count(),
                synced,
                synced == null ? null : SyncFreshness.of(synced, interval, now));
    }
}
