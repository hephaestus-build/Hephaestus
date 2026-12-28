package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

record MentoringComment(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID feedbackId,
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID reviewId,

        @Schema(requiredMode = RequiredMode.REQUIRED) @Nullable
        ItemRefDTO item,

        @Schema(requiredMode = RequiredMode.REQUIRED) State state,

        @Schema(requiredMode = RequiredMode.REQUIRED) @Nullable
        Instant postedAt,

        @Schema(requiredMode = RequiredMode.REQUIRED) Instant attemptedAt) {

    @Schema(name = "MentoringCommentState")
    enum State {
        POSTED,
        UPDATED,
        REMOVED,
        FAILED,
        UNCONFIRMED,
        REMOVAL_FAILED,
        PENDING
    }
}
