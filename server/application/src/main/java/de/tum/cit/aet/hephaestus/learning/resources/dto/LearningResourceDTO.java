package de.tum.cit.aet.hephaestus.learning.resources.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.ListedEntry;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LinkedLearningEntryDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Objects;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningResourceDTO(
        String key,
        LearningType type,
        String name,
        String summary,
        LearningSource source,

        @Schema(description = "The entries in use that it helps with")
        List<LinkedLearningEntryDTO> helpsWith,

        @Schema(
                description =
                        "The guides, examples and cases in use of a practice, in their order. Empty for every other type")
        List<LinkedLearningEntryDTO> helpedBy) {
    public static LearningResourceDTO of(ListedEntry entry) {
        return new LearningResourceDTO(
                entry.key(),
                entry.type(),
                entry.name(),
                entry.summary(),
                Objects.requireNonNull(entry.source()),
                entry.helpsWith(),
                entry.helpedBy());
    }
}
