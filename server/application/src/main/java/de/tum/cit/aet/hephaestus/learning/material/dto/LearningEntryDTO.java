package de.tum.cit.aet.hephaestus.learning.material.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningRefDTO;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningState;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** One entry as people read it: the words of its current version, and the entries that belong to it. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningEntryDTO(
        String key,
        LearningKind kind,
        LearningState state,
        String name,
        String summary,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String page,

        List<LearningPictureDTO> pictures,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String icon,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String color,

        int version,
        Instant publishedAt,

        @Schema(description = "What explains this competency, in its order. Empty for material")
        List<LearningRefDTO> material,

        @Schema(description = "The competencies that this material explains. Empty for a competency")
        List<LearningRefDTO> competencies) {}
