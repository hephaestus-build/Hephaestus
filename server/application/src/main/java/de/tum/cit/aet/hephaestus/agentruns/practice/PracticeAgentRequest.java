package de.tum.cit.aet.hephaestus.agentruns.practice;

import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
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
        @Nullable String apiProtocol,
        @Nullable String upstreamModelId,
        @Nullable Integer contextWindow,
        @Nullable Integer maxOutputTokens,
        @Nullable ReasoningEffort reasoningEffort,
        String jobToken,
        int timeoutSeconds,
        boolean forcedToolChoice,
        int sessionLimit) {
    public PracticeAgentRequest {
        if ((apiProtocol == null) != (upstreamModelId == null))
            throw new IllegalArgumentException("The protocol and model must be supplied together");
        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException("timeoutSeconds must be positive, got: " + timeoutSeconds);
        }
        if (apiProtocol == null ? sessionLimit != 0 : sessionLimit <= 0) {
            throw new IllegalArgumentException("Invalid sessionLimit for the review model: " + sessionLimit);
        }
        if (jobToken == null || jobToken.isBlank()) {
            throw new IllegalArgumentException("The sandbox needs a job token");
        }
    }

    @Override
    public String toString() {
        return "PracticeAgentRequest[apiProtocol=" + apiProtocol + ", upstreamModelId=" + upstreamModelId
                + ", jobToken=***, timeoutSeconds=" + timeoutSeconds + ", sessionLimit=" + sessionLimit + "]";
    }
}
