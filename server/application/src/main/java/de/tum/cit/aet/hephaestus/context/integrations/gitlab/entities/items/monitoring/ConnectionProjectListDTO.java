package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "The projects that a GitLab connection includes, also those that are paused")
public record ConnectionProjectListDTO(
        @NonNull List<ConnectionProjectDTO> projects,

        @Schema(
                requiredMode = RequiredMode.REQUIRED,
                description = "Whether a project that GitLab adds to the group later is included too. A paused or ended"
                        + " one is not")
        boolean newProjects) {}
