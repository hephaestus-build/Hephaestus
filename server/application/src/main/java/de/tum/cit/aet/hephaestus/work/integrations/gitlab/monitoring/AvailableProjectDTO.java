package de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

@Schema(description = "A project that an admin can include")
public record AvailableProjectDTO(
        @NonNull @Schema(description = "ID of the project in GitLab")
        String nativeId,

        @NonNull @Schema(description = "Path with its groups")
        String path,

        @NonNull @Schema(description = "Path of the group that holds it")
        String group) {}
