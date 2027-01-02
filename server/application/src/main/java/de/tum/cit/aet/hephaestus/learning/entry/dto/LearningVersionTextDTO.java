package de.tum.cit.aet.hephaestus.learning.entry.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.learning.LearningSource;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The words of one published version. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningVersionTextDTO(
        int number,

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

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        LearningPlaceDTO place,

        @Schema(description = "The place is in work that you cannot open, so this answer leaves it out")
        boolean placeHidden) {
    public static LearningVersionTextDTO of(int number, LearningContentDTO content, boolean placeHidden) {
        return new LearningVersionTextDTO(
                number,
                content.name(),
                content.summary(),
                content.page(),
                content.pictures(),
                content.doneWhen(),
                content.minutes(),
                content.source(),
                content.webAddress(),
                placeHidden ? null : content.place(),
                placeHidden);
    }
}
