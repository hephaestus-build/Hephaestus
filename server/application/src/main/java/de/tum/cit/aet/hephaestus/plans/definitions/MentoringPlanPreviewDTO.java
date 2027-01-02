package de.tum.cit.aet.hephaestus.plans.definitions;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import org.jspecify.annotations.NonNull;

record MentoringPlanPreviewDTO(
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The revision of the draft that this shows")
        long revision,

        @NonNull @Schema(description = "What must change before the draft can be previewed")
        List<PlanCheck.Problem> problems,

        @NonNull @Schema(description = "What the plan would do for invented people. Empty while the draft has problems")
        List<PlanPreview.Timeline> timelines) {}
