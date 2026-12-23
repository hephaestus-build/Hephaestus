package de.tum.cit.aet.hephaestus.reviews.review.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** One planned pair of a review: what became of one practice on one item. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReviewPairDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String practiceSlug,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReviewPairStatus status,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The stored code of why the pair is withheld, still listed or not reviewed: a candidate"
                        + " refusal, a staging code or the review's stop reason. Null for a judged or reused pair."
                        + " On a personal review, RESULT_WITHHELD stands for a reason that staff do not read."
                        + " Map each known code to a fixed line and every other code to one generic line. A reason is"
                        + " never a claim about the work.")
        @Nullable
        String reason,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "The observation of a judged pair, or the reused observation of a reused pair. Null for"
                        + " every other status, and for an observation that the reader may not read: one of a personal"
                        + " review, or of a team that the reader is not in.")
        @Nullable
        UUID resultId) {}
