package de.tum.cit.aet.hephaestus.mentor.feedback.dto;

import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackUsefulness;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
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
                        "Whether the page told the person that the workspace admins can read this response. It counts"
                                + " when a response begins. A change keeps who can read the response.")
        Boolean adminsMayRead) {}
