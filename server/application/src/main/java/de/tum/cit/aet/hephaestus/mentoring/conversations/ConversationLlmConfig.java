package de.tum.cit.aet.hephaestus.mentoring.conversations;

import de.tum.cit.aet.hephaestus.ai.models.ReasoningEffort;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.config.ModelAssignmentLimits;
import de.tum.cit.aet.hephaestus.ai.models.run.model.AdmittedRunModel;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelTarget;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * Slim projection of the LLM fields a Hephaestus turn runs with — the
 * same resolved, non-secret shape the practice-review path freezes into {@code ConfigSnapshot}.
 *
 * @param price the rates frozen at admission, opaque to Hephaestus
 */
public record ConversationLlmConfig(
        String apiProtocol,
        String baseUrl,
        String upstreamModelId,
        @Nullable Integer contextWindow,
        @Nullable Integer maxOutputTokens,
        @Nullable ReasoningEffort reasoningEffort,
        @Nullable UsageFundingSource connectionScope,
        @Nullable Long connectionId,
        @Nullable Long modelId,
        @Nullable Long workspaceId,
        JsonNode price,
        int timeoutSeconds) {
    public ConversationLlmConfig {
        // Reserve shutdown time even for bindings persisted below the runnable floor or above the Hephaestus turn
        // ceiling.
        timeoutSeconds = Math.clamp(
                timeoutSeconds,
                ModelAssignmentLimits.MIN_RUN_SECONDS,
                ModelAssignmentLimits.MAX_CONVERSATION_TURN_SECONDS);
    }

    /** The model this turn's calls go to. */
    public ModelTarget target() {
        return new ModelTarget(connectionScope, connectionId, modelId, workspaceId);
    }

    public static ConversationLlmConfig fromAdmission(AdmittedRunModel admitted) {
        ModelTarget target = admitted.target();
        return new ConversationLlmConfig(
                admitted.protocol(),
                admitted.baseUrl(),
                admitted.upstreamModelId(),
                admitted.contextWindow(),
                admitted.maxOutputTokens(),
                admitted.reasoningEffort(),
                target.scope(),
                target.connectionId(),
                target.modelId(),
                target.workspaceId(),
                admitted.price(),
                admitted.timeoutSeconds());
    }
}
