package de.tum.cit.aet.hephaestus.workspaces.practices.review.setup;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

/** The review setup that a team project is offered and the practices it contains at the time of the offer. */
public record TeamReviewSetupDTO(
        @Schema(description = "The setup. A member submits work for review with it.") @NonNull
        UUID id,

        @Schema(description = "The practices that review the team's work, in ascending ID order.") @NonNull
        List<Long> practiceIds) {}
