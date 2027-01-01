package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.dto;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackCopySummaryDTO;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One card on the person's practice page. {@code kind} says what the card can show: the words of the feedback, or only
 * the work and the copy on it, when the page cannot show the words but the copy is still live.
 */
@Schema(
        oneOf = {PracticePageFeedbackDTO.class, PracticePageCopyOnlyDTO.class},
        discriminatorProperty = "kind",
        discriminatorMapping = {
            @DiscriminatorMapping(value = "FEEDBACK", schema = PracticePageFeedbackDTO.class),
            @DiscriminatorMapping(value = "REPLACED", schema = PracticePageFeedbackDTO.class),
            @DiscriminatorMapping(value = "COPY_ONLY", schema = PracticePageCopyOnlyDTO.class)
        })
public sealed interface PracticePageCardDTO permits PracticePageFeedbackDTO, PracticePageCopyOnlyDTO {

    String FEEDBACK = "FEEDBACK";
    String REPLACED = "REPLACED";
    String COPY_ONLY = "COPY_ONLY";

    String kind();

    UUID id();

    Instant preparedAt();

    @Nullable
    FeedbackCopySummaryDTO copy();
}
