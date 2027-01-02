package de.tum.cit.aet.hephaestus.context.sync.api;

import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;
import org.jspecify.annotations.Nullable;

@Schema(description = "What a sync job does now, or did last")
public record SyncJobProgressDTO(
        @Nullable
        @Schema(
                description = "The part of the sync that runs. A client accepts a value that it does not know",
                examples = {"issues", "pullRequests"})
        String phase,

        @Nullable @Schema(description = "One sentence that says what the sync does")
        String currentStep,

        @Nullable @Schema(description = "The repository, channel or collection that the sync works on")
        String currentRepository,

        @Nullable @Schema(description = "How many units of this phase are complete")
        Integer unitsCompleted,

        @Nullable @Schema(description = "How many units this phase has, if known")
        Integer unitsTotal) {
    /** The column is free JSON and an earlier release may have written the row, so a value of another type counts as absent. */
    static @Nullable SyncJobProgressDTO from(@Nullable Map<String, Object> stored) {
        if (stored == null || stored.isEmpty()) return null;
        return new SyncJobProgressDTO(
                text(stored.get(SyncProgress.KEY_PHASE)),
                text(stored.get(SyncProgress.KEY_CURRENT_STEP)),
                text(stored.get(SyncProgress.KEY_CURRENT_REPOSITORY)),
                count(stored.get(SyncProgress.KEY_UNITS_COMPLETED)),
                count(stored.get(SyncProgress.KEY_UNITS_TOTAL)));
    }

    private static @Nullable String text(@Nullable Object value) {
        return value instanceof String text && !text.isBlank() ? text : null;
    }

    private static @Nullable Integer count(@Nullable Object value) {
        return value instanceof Integer count ? count : null;
    }
}
