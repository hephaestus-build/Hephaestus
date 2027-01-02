package de.tum.cit.aet.hephaestus.context.sync.api;

import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

@Schema(description = "Manual sync trigger request body")
public record TriggerSyncJobRequestDTO(
        // @NonNull marks the field OpenAPI-required + enables static null-analysis; jakarta @NotNull is what
        // actually rejects a missing/null `type` at runtime with a 400 (rather than a misleading 409 from the
        // NOT-NULL column downstream). Both are needed.
        @NonNull
        @NotNull
        @Schema(
                implementation = String.class,
                allowableValues = {"INITIAL", "RECONCILIATION", "BACKFILL"},
                description = "Use RECONCILIATION for a full sync or BACKFILL for historical data. "
                        + "INITIAL belongs to activation. A manual request for it returns 409.")
        SyncJobType type) {}
