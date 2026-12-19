package de.tum.cit.aet.hephaestus.agentruns.run.model;

import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
import org.jspecify.annotations.Nullable;

/**
 * The model that a route resolves to now, as a review pins it in its method. {@link ModelRoute#target} names its
 * catalog row.
 *
 * @param protocol the wire name of the model's protocol
 */
public record ModelPin(
        String protocol,
        String upstreamModelId,
        @Nullable Integer contextWindow,
        @Nullable Integer maxOutputTokens,
        @Nullable ReasoningEffort reasoningEffort) {}
