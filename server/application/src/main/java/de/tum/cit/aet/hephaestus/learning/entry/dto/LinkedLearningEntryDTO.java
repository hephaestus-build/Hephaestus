package de.tum.cit.aet.hephaestus.learning.entry.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/** An entry at the other end of a link, with what a reader needs to choose it. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record LinkedLearningEntryDTO(
        String key,
        LearningKind kind,
        LearningType type,
        String name,
        LearningState state,
        String summary,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "Only of an activity")
        @Nullable
        Integer minutes,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "Only of a resource")
        @Nullable
        LearningSource source) {}
