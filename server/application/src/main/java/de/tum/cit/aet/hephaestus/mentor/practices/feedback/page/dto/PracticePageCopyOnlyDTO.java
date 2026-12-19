package de.tum.cit.aet.hephaestus.mentor.practices.feedback.page.dto;

import de.tum.cit.aet.hephaestus.mentor.practices.feedback.dto.FeedbackCopySummaryDTO;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/**
 * A card whose words the page cannot show, while its copy on the work offers the person a command or a send of it runs:
 * only the work and the copy. The feedback was replaced before anyone answered it, never passed delivery, its practice
 * no longer sends feedback to the page, or its evidence is gone. It takes no answer and is never new.
 */
@Schema(name = "PracticePageCopyOnlyDTO")
public record PracticePageCopyOnlyDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = "COPY_ONLY")
        String kind,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ItemRefDTO item,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant preparedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackCopySummaryDTO copy)
        implements PracticePageCardDTO {

    public PracticePageCopyOnlyDTO(UUID id, ItemRefDTO item, Instant preparedAt, FeedbackCopySummaryDTO copy) {
        this(COPY_ONLY, id, item, preparedAt, copy);
    }
}
