package de.tum.cit.aet.hephaestus.ai.models;

import org.jspecify.annotations.Nullable;

/**
 * The runtime shape of an LLM model after a binding is resolved, whichever catalog it came from.
 *
 * <p>Deliberately carries NO credential: a record's generated {@code toString()} covers every
 * component, so an API key here would leak into any log line. A check of a model reads the key
 * separately by {@link LlmModelResolver#resolveProbeCredential}.
 *
 * <p>{@code apiProtocol} is Pi's own {@code api} token, passed through verbatim.
 */
public record ResolvedLlmModel(
        String baseUrl,
        String apiProtocol,
        String upstreamModelId,
        @Nullable Integer contextWindow,
        @Nullable Integer maxOutputTokens,
        @Nullable ReasoningEffort reasoningEffort,
        boolean forcedToolChoice,
        @Nullable Integer imageTokens) {}
