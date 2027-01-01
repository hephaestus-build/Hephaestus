package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** What a practice-page card says about its copy on the work before the person opens the copy. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record FeedbackCopySummaryDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) FeedbackCardCopyState state,

        /* Only a staged copy has one: the latest time that posting may start, after which the copy is not posted. */
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @Nullable
        Instant deadline,

        /* Whether a disagreement with this card can also remove a comment. The copy can be about other points only. */
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean removable) {}
