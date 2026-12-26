package de.tum.cit.aet.hephaestus.practices.practice.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.version.ClosedPracticeInput;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record SetFeedbackModeRequestDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @JsonProperty(required = true) @Nullable
        FeedbackMode feedbackMode,

        @Schema(
                requiredMode = Schema.RequiredMode.NOT_REQUIRED,
                description = "Whether this override lets a copy appear on the work. Null leaves it as it is. A null"
                        + " feedbackMode resets the override, and this switch with it. An override only narrows:"
                        + " it cannot turn on what the workspace turned off.")
        @Nullable
        Boolean workCopyEnabled)
        implements ClosedPracticeInput {}
