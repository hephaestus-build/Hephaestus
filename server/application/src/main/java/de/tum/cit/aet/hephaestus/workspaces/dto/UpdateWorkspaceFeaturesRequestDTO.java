package de.tum.cit.aet.hephaestus.workspaces.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/**
 * Turns workspace features on or off. All fields are nullable — {@code null} means "no change" (PATCH semantics).
 */
@Schema(description = "Request to turn workspace features on or off. Null fields are left unchanged.")
public record UpdateWorkspaceFeaturesRequestDTO(
        @Schema(description = "Enable the practice review feature") @Nullable
        Boolean practicesEnabled,

        @Schema(description = "Enable automatic practice reviews triggered by PR events") @Nullable
        Boolean practiceReviewEventEnabled,

        @Schema(description = "Enable manual practice reviews triggered through a bot command") @Nullable
        Boolean practiceReviewRequestEnabled,

        @Schema(
                description =
                        "Enable team mentoring for the workspace's team projects. While it is on, an AI model can read the work that a team submits.")
        @Nullable
        Boolean teamMentorEnabled) {}
