package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A provider event that failed for good: its provider, why, and whether someone replayed it. */
public record FailedEventDTO(
        @NonNull Long id,
        @NonNull IntegrationKind provider,
        @NonNull String errorClass,
        @NonNull Instant receivedAt,
        @NonNull Instant failedAt,
        @Nullable Instant replayedAt,
        @Nullable Long replayedBy,

        @Schema(
                description = "The earliest time a replay can run after a rate limit. The wait is at most 24 hours."
                        + " Absent when no provider wait remains.")
        @Nullable
        Instant earliestRetryAt,

        @Schema(description = "Why nobody replays the event. Absent while the event is open.") @Nullable
        FailedEventCloseReason closeReason,

        @Nullable Instant closedAt,
        @Nullable Long closedBy) {
    static FailedEventDTO from(ProviderEventStore.FailedEvent row) {
        var closure = row.closure();
        return new FailedEventDTO(
                row.id(),
                row.provider(),
                row.errorClass(),
                row.receivedAt(),
                row.failedAt(),
                row.replayedAt(),
                row.replayedBy(),
                row.earliestRetryAt(),
                closure == null ? null : closure.reason(),
                closure == null ? null : closure.at(),
                closure == null ? null : closure.by());
    }
}
