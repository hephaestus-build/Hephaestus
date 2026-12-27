package de.tum.cit.aet.hephaestus.work.workspace;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

public record WorkspaceSetupDTO(
        @Schema(
                description = "Whether the workspace lacks an active GitHub or GitLab connection or a repository in"
                        + " review scope. Present only for workspace admins and owners.")
        @Nullable
        Boolean open) {}
