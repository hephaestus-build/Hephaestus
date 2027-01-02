package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheckFacts;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The facts of a check that a workspace admin reads.
 *
 * @param modelAllowed whether the person's AI choice allows the model
 * @param deliveryEnabled whether the person allows comments on the work
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record FeedbackCheckFactsDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean inScope,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean evidenceAllowed,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean modelAllowed,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean deliveryEnabled,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean incorrectBasis,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean currentVersion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean approvalCurrent,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean writeStarted) {

    public static FeedbackCheckFactsDTO from(FeedbackCheckFacts facts) {
        return new FeedbackCheckFactsDTO(
                facts.inScope(),
                facts.evidenceAllowed(),
                facts.modelAllowed(),
                facts.deliveryEnabled(),
                facts.incorrectBasis(),
                facts.currentVersion(),
                facts.approvalCurrent(),
                facts.writeStarted());
    }
}
