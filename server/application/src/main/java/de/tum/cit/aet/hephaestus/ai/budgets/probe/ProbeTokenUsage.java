package de.tum.cit.aet.hephaestus.ai.budgets.probe;

import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEvent;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * Normalized usage buckets for one probe response.
 *
 * @param billableInputTokens uncached input tokens; the prompt total of the provider includes cache reads and
 *     writes
 * @param reasoningTokens already counted inside {@link #outputTokens}; reported, never priced twice
 */
record ProbeTokenUsage(
        int billableInputTokens, int outputTokens, int reasoningTokens, int cacheReadTokens, int cacheWriteTokens) {

    LlmUsageEvent.CallUsage toCallUsage() {
        return new LlmUsageEvent.CallUsage(
                billableInputTokens, outputTokens, cacheReadTokens, cacheWriteTokens, reasoningTokens, 0);
    }

    /**
     * Reads the usage block of one non-streamed response.
     *
     * @return {@code null} when the response reports no token count
     */
    static @Nullable ProbeTokenUsage from(JsonNode body) {
        JsonNode usage = body.get("usage");
        if (usage == null || !usage.isObject()) {
            return null;
        }
        int input = requiredCount(usage, "prompt_tokens");
        int output = requiredCount(usage, "completion_tokens");
        int cacheRead = cacheReadTokens(usage);
        int cacheWrite = cacheWriteTokens(usage.path("prompt_tokens_details"));
        int reasoning = count(usage.path("completion_tokens_details"), "reasoning_tokens");
        if ((long) cacheRead + cacheWrite > input) {
            throw new IllegalArgumentException("Cache token details exceed input tokens");
        }
        return new ProbeTokenUsage(input - cacheRead - cacheWrite, output, reasoning, cacheRead, cacheWrite);
    }

    /** OpenAI-compatible completions retain the native SDK's nested, cache-hit, then top-level precedence. */
    private static int cacheReadTokens(JsonNode usage) {
        Integer nested = optionalCount(usage.path("prompt_tokens_details"), "cached_tokens");
        if (nested != null) {
            return nested;
        }
        Integer cacheHit = optionalCount(usage, "prompt_cache_hit_tokens");
        return cacheHit != null ? cacheHit : count(usage, "cached_tokens");
    }

    private static int cacheWriteTokens(JsonNode details) {
        Integer standard = optionalCount(details, "cache_write_tokens");
        Integer logos = optionalCount(details, "created_cache_tokens");
        if (standard != null && logos != null && !standard.equals(logos)) {
            throw new IllegalArgumentException("Conflicting cache-write token details");
        }
        return standard != null ? standard : logos != null ? logos : 0;
    }

    private static int count(JsonNode owner, String field) {
        Integer value = optionalCount(owner, field);
        return value != null ? value : 0;
    }

    private static int requiredCount(JsonNode owner, String field) {
        Integer value = optionalCount(owner, field);
        if (value == null) {
            throw new IllegalArgumentException("Missing token count: " + field);
        }
        return value;
    }

    private static @Nullable Integer optionalCount(JsonNode owner, String field) {
        JsonNode value = owner.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0) {
            throw new IllegalArgumentException("Invalid token count: " + field);
        }
        return value.intValue();
    }
}
