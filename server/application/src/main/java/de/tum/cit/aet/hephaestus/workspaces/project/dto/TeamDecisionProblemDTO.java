package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

@Schema(description = "The problem that a team decision is about, as you can read it now")
public record TeamDecisionProblemDTO(
        @NonNull UUID problemId,

        @Schema(description = "The submitted version that the problem was found in") @NonNull
        UUID versionId,

        @NonNull String summary) {}
