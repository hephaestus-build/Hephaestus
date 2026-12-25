package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import org.jspecify.annotations.NonNull;

@Schema(description = "A workspace whose member the session's account is, for a private review without a team project")
public record HostWorkspaceDTO(
        @NonNull String slug,
        @NonNull String name,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "Whether the workspace takes a board for a private review now: it lets AI read shared"
                        + " work, and members can ask for reviews. A host shows the workspace also when it does not.")
        boolean privateReviews) {}
