package de.tum.cit.aet.hephaestus.practices.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackModeSource;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record FeedbackModeAssignmentDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        FeedbackMode override,

        FeedbackMode effective,
        FeedbackModeSource source,

        @Schema(description = "Whether the override lets a copy appear on the work. False drops only that place.")
        boolean workCopyEnabled,

        @Schema(
                description = "Whether the workspace, the group and the practice all let a copy appear on the work."
                        + " Only the Automatic mode posts there.")
        boolean workCopyInEffect) {}
