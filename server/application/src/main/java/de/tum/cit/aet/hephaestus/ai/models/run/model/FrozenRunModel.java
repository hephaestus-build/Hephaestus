package de.tum.cit.aet.hephaestus.ai.models.run.model;

import de.tum.cit.aet.hephaestus.ai.models.ReasoningEffort;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * A model that AI Models froze for a run, with the facts the run reads from it. The run stores {@link #json} as it is
 * and changes it only through {@link RunModelAdmission}: only AI Models reads or writes its fields.
 *
 * @param protocol the wire name of the protocol the sandbox speaks to the gateway
 * @param tier the tier slot of the assignment that supplied the model
 * @param imageTokens the most input tokens that one image costs; null for a model that cannot read images
 * @param timeoutSeconds how long one attempt of the run may work
 */
public record FrozenRunModel(
        JsonNode json,
        ModelTarget target,
        @Nullable DataHandlingTier tier,
        String protocol,
        String upstreamModelId,
        @Nullable Integer contextWindow,
        @Nullable Integer maxOutputTokens,
        @Nullable ReasoningEffort reasoningEffort,
        boolean forcedToolChoice,
        @Nullable Integer imageTokens,
        int timeoutSeconds) {}
