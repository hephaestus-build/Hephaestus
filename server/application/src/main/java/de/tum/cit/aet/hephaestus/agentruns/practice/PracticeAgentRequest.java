package de.tum.cit.aet.hephaestus.agentruns.practice;

import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * Input for the sandbox of one practice review.
 *
 * @param jobToken the job's one proxy credential
 */
@NamedInterface(name = "sandbox", propagate = false)
public record PracticeAgentRequest(
        @Nullable String apiProtocol,
        @Nullable String upstreamModelId,
        @Nullable Integer contextWindow,
        @Nullable Integer maxOutputTokens,
        @Nullable ReasoningEffort reasoningEffort,
        String jobToken,
        int timeoutSeconds,
        boolean forcedToolChoice) {
    public PracticeAgentRequest {
        if ((apiProtocol == null) != (upstreamModelId == null))
            throw new IllegalArgumentException("The protocol and model must be supplied together");
        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException("timeoutSeconds must be positive, got: " + timeoutSeconds);
        }
        if (jobToken == null || jobToken.isBlank()) {
            throw new IllegalArgumentException("The sandbox needs a job token");
        }
    }

    @Override
    public String toString() {
        return "PracticeAgentRequest[apiProtocol=" + apiProtocol + ", upstreamModelId=" + upstreamModelId
                + ", jobToken=***, timeoutSeconds=" + timeoutSeconds + "]";
    }
}
