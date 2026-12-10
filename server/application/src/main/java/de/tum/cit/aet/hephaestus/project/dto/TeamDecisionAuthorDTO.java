package de.tum.cit.aet.hephaestus.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import org.jspecify.annotations.NonNull;

@Schema(description = "The member who recorded a team decision")
public record TeamDecisionAuthorDTO(
        @NonNull String displayName,
        @Schema(description = "Whether you recorded it", requiredMode = RequiredMode.REQUIRED) boolean you,
        @Schema(
                        description = "Whether that person is no longer a member of the team",
                        requiredMode = RequiredMode.REQUIRED)
                boolean former) {}
