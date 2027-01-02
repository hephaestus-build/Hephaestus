package de.tum.cit.aet.hephaestus.plans.goals;

import de.tum.cit.aet.hephaestus.platform.web.Storable;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

/** At least the words or the outcome. The server chooses the ID. */
public record AddGoalRequestDTO(
        @Schema(description = "The goal in your own words") @Storable @Nullable
        String words,

        @Schema(description = "The key of a competency or learning outcome in use of this workspace")
        @Size(max = 64)
        @Storable
        @Nullable
        String outcome,

        @Schema(
                description = "Whether the goal counts in every workspace. Without this field it counts only where you"
                        + " write it. A goal that names an outcome stays in its workspace")
        @Nullable
        Boolean everywhere) {}
