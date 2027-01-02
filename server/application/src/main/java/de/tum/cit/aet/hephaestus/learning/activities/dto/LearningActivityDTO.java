package de.tum.cit.aet.hephaestus.learning.activities.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.entry.ListedEntry;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LinkedLearningEntryDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningActivityDTO(
        String key,
        String name,
        String summary,

        @Schema(description = "How someone notices that it worked")
        String doneWhen,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer minutes,

        @Schema(description = "The outcomes in use that it helps with")
        List<LinkedLearningEntryDTO> helpsWith,

        @Schema(description = "The resources in use that help with it, in their order")
        List<LinkedLearningEntryDTO> helpedBy) {
    public static LearningActivityDTO of(ListedEntry entry) {
        return new LearningActivityDTO(
                entry.key(),
                entry.name(),
                entry.summary(),
                Objects.requireNonNull(entry.doneWhen()),
                entry.minutes(),
                entry.helpsWith(),
                entry.helpedBy());
    }
}
