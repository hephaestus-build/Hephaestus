package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.dto;

import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One card on the person's Profile. {@code kind} says what the card can show: the words of the feedback, or only
 * the comment on the work, when the page cannot show the words but the comment still stands.
 */
@Schema(
        oneOf = {PracticePageFeedbackDTO.class, PracticePageCommentOnlyDTO.class},
        discriminatorProperty = "kind",
        discriminatorMapping = {
            @DiscriminatorMapping(value = "FEEDBACK", schema = PracticePageFeedbackDTO.class),
            @DiscriminatorMapping(value = "REPLACED", schema = PracticePageFeedbackDTO.class),
            @DiscriminatorMapping(value = "COMMENT_ONLY", schema = PracticePageCommentOnlyDTO.class)
        })
public sealed interface PracticePageCardDTO permits PracticePageFeedbackDTO, PracticePageCommentOnlyDTO {

    String FEEDBACK = "FEEDBACK";
    String REPLACED = "REPLACED";
    String COMMENT_ONLY = "COMMENT_ONLY";

    String kind();

    UUID id();

    Instant preparedAt();

    @Nullable
    PracticePageCommentDTO comment();
}
