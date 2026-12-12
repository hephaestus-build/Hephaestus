package de.tum.cit.aet.hephaestus.practices.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackMode;
import io.swagger.v3.oas.annotations.media.Schema;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record FeedbackModeRollupDTO(
        int off,
        int onRequest,
        int approveFirst,
        int automatic,
        int automaticWorkCopyOff,
        FeedbackMode defaultMode,

        @Schema(description = "Whether the workspace stored a default mode. Without one, nothing posts on the work.")
        boolean defaultModeChosen,

        @Schema(description = "Whether the workspace default lets a copy appear on the work.")
        boolean defaultWorkCopyEnabled) {}
