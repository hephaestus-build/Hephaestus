package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

@Schema(description = "The review setup that a team project is offered")
public record TeamProjectReviewSetupDTO(
        @Schema(description = "The setup. A review of the team's work keeps it.") @NonNull
        UUID setupId,

        @Schema(
                description = "The slugs of the setup's practices that are in use, sorted. A practice that Hephaestus"
                        + " does not review stays named, and a review request of the team skips it.")
        @NonNull
        List<String> practiceSlugs) {}
