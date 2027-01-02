package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackUsefulness;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the recipient is saying about one delivered piece of feedback right now.
 *
 * <p>This is a complete replacement. Omitted dimensions are cleared.
 */
@Schema(description = "The complete response to delivered feedback")
public record FeedbackResponseRequestDTO(
        @Nullable @Schema(description = "How useful the feedback was")
        FeedbackUsefulness usefulness,

        @Nullable @Schema(description = "What the recipient decided to do with the feedback")
        FeedbackResolution resolution,

        @Nullable @Size(max = 2000) @Schema(description = "Optional note", maxLength = 2000)
        String comment,

        @Nullable
        @Schema(
                description =
                        "With DISAGREE, also removes the comments that Hephaestus posted about this point. A later"
                                + " response does not bring them back.")
        Boolean removeComment,

        @Nullable
        @Schema(
                description =
                        "Whether the page told the person that the workspace admins can read this response. Without it the"
                                + " response is closed to them. A change never opens a response that was closed.")
        Boolean adminsMayRead,

        @Nullable
        @Schema(
                description =
                        "The id of the response that the page showed, or nothing when it showed none. With adminsMayRead,"
                                + " the server refuses the request when another response is the current one. A retry with the same"
                                + " content succeeds.")
        UUID replacesId) {}
