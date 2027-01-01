package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackCopySummaryDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A card whose words the page cannot show, while its copy is on the work or a send of it runs:
 * only the work and the copy. The feedback was replaced before anyone answered it, never passed delivery, its practice
 * no longer sends feedback to the page, or its evidence is gone. The person never read its words here, so the card is
 * never new and records no answer of its own: a disagreement answers the feedback on the work.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "PracticePageCopyOnlyDTO")
public record PracticePageCopyOnlyDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "COPY_ONLY")
        String kind,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemRefDTO item,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant preparedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackCopySummaryDTO copy,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The feedback on the work that a disagreement with this card answers, to remove its"
                        + " comments. Null when Hephaestus can remove none of them now, and while it still tries to"
                        + " remove them")
        @Nullable
        UUID disagreeWith)
        implements PracticePageCardDTO {

    public PracticePageCopyOnlyDTO(
            UUID id, ItemRefDTO item, Instant preparedAt, FeedbackCopySummaryDTO copy, @Nullable UUID disagreeWith) {
        this(COPY_ONLY, id, item, preparedAt, copy, disagreeWith);
    }
}
