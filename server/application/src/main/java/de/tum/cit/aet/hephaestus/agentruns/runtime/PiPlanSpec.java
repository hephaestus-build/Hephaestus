package de.tum.cit.aet.hephaestus.agentruns.runtime;

import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * Inputs for {@link PiRuntimeFactory#build(PiPlanSpec)}.
 *
 * @param apiProtocol Pi's own {@code api} token (e.g. {@code openai-completions}), passed verbatim
 *     into the {@code hephaestus} provider registration
 * @param jobToken the job-scoped bearer credential the sandbox authenticates to the LLM proxy with;
 *     required, because that proxy is the only path a sandbox has to a model
 * @param timeoutSeconds the time the runner has from its start; its work budget is this less
 *     {@link PiRuntimeFactory#TIMEOUT_BUFFER_SECONDS}
 */
@NamedInterface(name = "sandbox", propagate = false)
public record PiPlanSpec(
        @Nullable String apiProtocol,
        @Nullable String upstreamModelId,
        @Nullable Integer contextWindow,
        @Nullable Integer maxOutputTokens,
        @Nullable ReasoningEffort reasoningEffort,
        @Nullable String jobToken,
        int timeoutSeconds,
        PiRunnerProfile runnerProfile,
        boolean forcedToolChoice) {
    public PiPlanSpec {
        if ((apiProtocol == null && upstreamModelId != null) || (apiProtocol != null && apiProtocol.isBlank())) {
            throw new IllegalArgumentException("apiProtocol must not be blank");
        }
        if ((upstreamModelId == null && apiProtocol != null)
                || (upstreamModelId != null && upstreamModelId.isBlank())) {
            throw new IllegalArgumentException("upstreamModelId must not be blank");
        }
        Objects.requireNonNull(runnerProfile, "runnerProfile");
        if (runnerProfile.runnerScript() == null || runnerProfile.runnerScript().isBlank()) {
            throw new IllegalArgumentException("runnerProfile.runnerScript() must not be blank");
        }
        if (timeoutSeconds <= PiRuntimeFactory.TIMEOUT_BUFFER_SECONDS) {
            throw new IllegalArgumentException(
                    "timeoutSeconds must exceed TIMEOUT_BUFFER_SECONDS=" + PiRuntimeFactory.TIMEOUT_BUFFER_SECONDS
                            + ", got "
                            + timeoutSeconds);
        }
        if (jobToken == null || jobToken.isBlank()) {
            throw new IllegalArgumentException("jobToken is required — every sandbox talks to the LLM proxy");
        }
    }

    @Override
    public String toString() {
        return "PiPlanSpec[apiProtocol=" + apiProtocol + ", upstreamModelId=" + upstreamModelId
                + ", jobToken=***, timeoutSeconds=" + timeoutSeconds + "]";
    }
}
