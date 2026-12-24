package de.tum.cit.aet.hephaestus.agentruns.practice;

import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * Input for the sandbox of one practice review. Carries no prompt — that travels in the
 * {@code task.json} envelope the handler writes.
 *
 * @param jobToken the job's one proxy credential
 */
@NamedInterface(name = "sandbox", propagate = false)
public record PracticeAgentRequest(
        String apiProtocol,
        String upstreamModelId,
        @Nullable Integer contextWindow,
        @Nullable Integer maxOutputTokens,
        @Nullable ReasoningEffort reasoningEffort,
        String jobToken,
        int timeoutSeconds,
        boolean forcedToolChoice,
        int sessionLimit) {
    public PracticeAgentRequest {
        Objects.requireNonNull(apiProtocol, "apiProtocol must not be null");
        Objects.requireNonNull(upstreamModelId, "upstreamModelId must not be null");
        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException("timeoutSeconds must be positive, got: " + timeoutSeconds);
        }
        if (sessionLimit <= 0) {
            throw new IllegalArgumentException("sessionLimit must be positive, got: " + sessionLimit);
        }
        if (jobToken == null || jobToken.isBlank()) {
            throw new IllegalArgumentException("jobToken is required — every sandbox talks to the LLM proxy");
        }
    }

    @Override
    public String toString() {
        return "PracticeAgentRequest[apiProtocol=" + apiProtocol + ", upstreamModelId=" + upstreamModelId
                + ", jobToken=***, timeoutSeconds=" + timeoutSeconds + ", sessionLimit=" + sessionLimit + "]";
    }
}
