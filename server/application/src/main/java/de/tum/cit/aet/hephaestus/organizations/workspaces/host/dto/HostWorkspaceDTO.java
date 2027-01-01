package de.tum.cit.aet.hephaestus.organizations.workspaces.host.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import org.jspecify.annotations.NonNull;

@Schema(description = "A workspace whose member the session's account is")
public record HostWorkspaceDTO(
        @NonNull String slug,
        @NonNull String name,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "Whether the workspace takes a board for a board review now: it lets AI read shared"
                        + " work, and members can ask for reviews. A host shows the workspace also when it does not.")
        boolean boardReviews,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "Whether the member can change the workspace's practices")
        boolean managesPractices) {}
