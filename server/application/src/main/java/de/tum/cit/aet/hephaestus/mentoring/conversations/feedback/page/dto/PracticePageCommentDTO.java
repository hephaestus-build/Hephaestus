package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** The comment on the work about the same feedback, as its tool shows it now. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record PracticePageCommentDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemRefDTO item,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant postedAt,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Opens the comment in its tool. Null when the tool gives no address for it")
        @Nullable
        String url,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "Whether a disagreement with this card can also remove the comment")
        boolean removable) {}
