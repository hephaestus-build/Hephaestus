package de.tum.cit.aet.hephaestus.learning.entry.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.LearningRefDTO;
import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** One entry as people read it: the words of its current version, and the entries that belong to it. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningEntryDTO(
        String key,
        LearningKind kind,
        LearningType type,
        LearningState state,
        String name,
        String summary,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String page,

        List<LearningPictureDTO> pictures,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String doneWhen,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        Integer minutes,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        LearningSource source,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String webAddress,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "Null if the item is gone, and with placeHidden")
        @Nullable
        LearningPlaceDTO place,

        @Schema(description = "The place is in work that you cannot open, so this answer leaves it out")
        boolean placeHidden,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String icon,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String color,

        int version,
        Instant publishedAt,

        @Schema(description = "The entries in use that this one helps with")
        List<LinkedLearningEntryDTO> helpsWith,

        @Schema(description = "The entries in use that help with this one, in their order")
        List<LinkedLearningEntryDTO> helpedBy) {
    public static LearningEntryDTO of(
            LearningRefDTO ref,
            LearningContentDTO content,
            @Nullable String icon,
            @Nullable String color,
            int version,
            Instant publishedAt,
            List<LinkedLearningEntryDTO> helpsWith,
            List<LinkedLearningEntryDTO> helpedBy) {
        return new LearningEntryDTO(
                ref.key(),
                ref.kind(),
                ref.type(),
                ref.state(),
                content.name(),
                content.summary(),
                content.page(),
                content.pictures(),
                content.doneWhen(),
                content.minutes(),
                content.source(),
                content.webAddress(),
                content.place(),
                false,
                icon,
                color,
                version,
                publishedAt,
                helpsWith,
                helpedBy);
    }

    /** The same entry for a reader who cannot open the place. */
    public LearningEntryDTO withoutPlace() {
        return new LearningEntryDTO(
                key,
                kind,
                type,
                state,
                name,
                summary,
                page,
                pictures,
                doneWhen,
                minutes,
                source,
                webAddress,
                null,
                true,
                icon,
                color,
                version,
                publishedAt,
                helpsWith,
                helpedBy);
    }
}
