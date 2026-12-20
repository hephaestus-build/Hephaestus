package de.tum.cit.aet.hephaestus.agentruns.runtime;

import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** Parsed result of an agent execution. Shared across Pi-based agent variants. */
@NamedInterface(name = "sandbox", propagate = false)
public record AgentResult(
        boolean success,
        Map<String, Object> output,
        @Nullable LlmUsage usage) {
    public AgentResult {
        output = output != null ? Map.copyOf(output) : Map.of();
    }

    public AgentResult(boolean success, Map<String, Object> output) {
        this(success, output, null);
    }

    /** LLM usage. */
    @NamedInterface(name = "sandbox", propagate = false)
    public record LlmUsage(
            @Nullable String model,
            @Nullable Integer inputTokens,
            @Nullable Integer outputTokens,
            @Nullable Integer reasoningTokens,
            @Nullable Integer cacheReadTokens,
            @Nullable Integer cacheWriteTokens,
            @Nullable Double costUsd,
            int totalCalls) {}
}
