package de.tum.cit.aet.hephaestus.plans.programs;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import org.jspecify.annotations.NonNull;

record ProgramPreviewDTO(
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The revision of the draft that this shows")
        long revision,

        @NonNull @Schema(description = "What must change before the draft can be previewed")
        List<ProgramValidation.Problem> problems,

        @NonNull
        @Schema(description = "What the program would do for invented people. Empty while the draft has problems")
        List<ProgramPreview.Timeline> timelines) {}
