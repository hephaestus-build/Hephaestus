package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

@Schema(description = "Whether a project that GitLab adds to the group later is included too")
public record UpdateConnectionProjectsRequestDTO(
        @NonNull @NotNull Boolean newProjects) {}
