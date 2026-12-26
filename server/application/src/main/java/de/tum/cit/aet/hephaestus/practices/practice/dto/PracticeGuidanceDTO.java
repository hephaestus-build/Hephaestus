package de.tum.cit.aet.hephaestus.practices.practice.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.practices.version.PracticeGuide;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVisual;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record PracticeGuidanceDTO(
        String practiceSlug,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        PracticeVisual visual,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        PracticeGuide guide) {}
