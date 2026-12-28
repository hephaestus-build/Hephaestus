package de.tum.cit.aet.hephaestus.reviews.practice;

import de.tum.cit.aet.hephaestus.agentruns.practice.PracticeAgentRequest;
import de.tum.cit.aet.hephaestus.agentruns.practice.PracticeRunnerProfile;
import de.tum.cit.aet.hephaestus.agentruns.practice.PracticeSandboxSpec;
import de.tum.cit.aet.hephaestus.agentruns.runtime.PiPlanSpec;
import de.tum.cit.aet.hephaestus.agentruns.runtime.PiRuntimeFactory;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.ReviewSandboxDefaults;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class PracticePiAdapter {

    private static final PracticeRunnerProfile PROFILE = new PracticeRunnerProfile();

    private final PiRuntimeFactory runtimeFactory;
    private final ReviewSandboxDefaults sandboxDefaults;
    private final PracticeReviewProperties reviewProperties;

    /** The runner reads it and registers it as the model's sampling temperature. */
    static final String SAMPLING_TEMPERATURE_ENV = "LLM_SAMPLING_TEMPERATURE";

    public PracticeSandboxSpec buildSandboxSpec(PracticeAgentRequest request) {
        PiRuntimeFactory.PiPlan plan = runtimeFactory.build(new PiPlanSpec(
                request.apiProtocol(),
                request.upstreamModelId(),
                request.contextWindow(),
                request.maxOutputTokens(),
                request.reasoningEffort(),
                request.jobToken(),
                request.timeoutSeconds(),
                PROFILE,
                request.forcedToolChoice()));
        Map<String, String> environment = new LinkedHashMap<>(plan.environment());
        Double temperature = reviewProperties.samplingTemperature();
        if (temperature != null) {
            environment.put(SAMPLING_TEMPERATURE_ENV, temperature.toString());
        }
        return new PracticeSandboxSpec(
                sandboxDefaults.image(),
                plan.command(),
                Map.copyOf(environment),
                plan.inputFiles(),
                plan.jobToken(),
                plan.promptDigest());
    }
}
