package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A card whose words the page cannot show, while its comment stands on the work. A newer card replaced it, or something
 * that its words rest on no longer counts or cannot be opened. It is never new and records no answer of its own: a
 * disagreement answers the feedback on the work.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "PracticePageCommentOnlyDTO")
public record PracticePageCommentOnlyDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "COMMENT_ONLY")
        String kind,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant preparedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) PracticePageCommentDTO comment,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The feedback on the work that a disagreement with this card answers, to remove the"
                        + " comment. Null when Hephaestus cannot remove it now")
        @Nullable
        UUID disagreeWith)
        implements PracticePageCardDTO {

    public PracticePageCommentOnlyDTO(
            UUID id, Instant preparedAt, PracticePageCommentDTO comment, @Nullable UUID disagreeWith) {
        this(COMMENT_ONLY, id, preparedAt, comment, disagreeWith);
    }
}
