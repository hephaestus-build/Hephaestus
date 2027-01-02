package de.tum.cit.aet.hephaestus.learning.outcomes.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.ListedEntry;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LinkedLearningEntryDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningOutcomeDTO(
        String key,
        LearningType type,
        String name,
        String summary,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "Only of a competency")
        @Nullable
        String icon,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "Only of a competency")
        @Nullable
        String color,

        @Schema(description = "The competencies in use of a learning outcome")
        List<LinkedLearningEntryDTO> helpsWith,

        @Schema(description = "What is in use and helps with it, in order: learning outcomes, activities and resources")
        List<LinkedLearningEntryDTO> helpedBy) {
    public static LearningOutcomeDTO of(ListedEntry entry) {
        return new LearningOutcomeDTO(
                entry.key(),
                entry.type(),
                entry.name(),
                entry.summary(),
                entry.icon(),
                entry.color(),
                entry.helpsWith(),
                entry.helpedBy());
    }
}
