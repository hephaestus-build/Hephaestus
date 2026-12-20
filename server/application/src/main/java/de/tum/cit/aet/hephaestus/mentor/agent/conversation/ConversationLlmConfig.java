package de.tum.cit.aet.hephaestus.mentor.agent.conversation;

import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
import de.tum.cit.aet.hephaestus.agentruns.config.ModelAssignmentLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.model.AdmittedRunModel;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.agentruns.runtime.PiRuntimeFactory;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * Slim projection of the LLM fields a Hephaestus turn runs with — the
 * same resolved, non-secret shape the practice-review path freezes into {@code ConfigSnapshot}.
 *
 * @param price the rates frozen at admission, opaque to Mentor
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
                PiRuntimeFactory.TIMEOUT_BUFFER_SECONDS + 1,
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
