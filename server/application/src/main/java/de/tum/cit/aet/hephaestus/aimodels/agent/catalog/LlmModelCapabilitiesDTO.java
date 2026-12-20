package de.tum.cit.aet.hephaestus.aimodels.agent.catalog;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/** A synthetic probe result, not a claim about the quality of the model's answers. */
public record LlmModelCapabilitiesDTO(
        @Nullable @Schema(description = "forced_tool_choice; null when the probe could not establish support")
        Boolean forcedToolChoice,

        @Nullable @Schema(description = "Why the test did not finish; null when it finished")
        ToolChoiceTestError error) {

    /** A finished test: the model makes the required call, or it rejects a required tool. */
    public static LlmModelCapabilitiesDTO finished(boolean forcedToolChoice) {
        return new LlmModelCapabilitiesDTO(forcedToolChoice, null);
    }

    /** A test that did not finish, so it establishes nothing. */
    public static LlmModelCapabilitiesDTO notFinished(ToolChoiceTestError error) {
        return new LlmModelCapabilitiesDTO(null, error);
    }
}
