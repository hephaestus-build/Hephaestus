package de.tum.cit.aet.hephaestus.reviews.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
import de.tum.cit.aet.hephaestus.agentruns.practice.PracticeAgentRequest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.PiRuntimeFactory;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.ReviewSandboxDefaults;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.runtime.PiResultParser;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.ObjectMapper;

class PracticePiAdapterTest extends BaseUnitTest {

    private static final String IMAGE = "ghcr.io/hephaestus-build/agent:0.73.2";
    private PracticePiAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = adapter(null);
    }

    private static PracticePiAdapter adapter(@Nullable Double samplingTemperature) {
        ObjectMapper mapper = new ObjectMapper();
        return new PracticePiAdapter(
                new PiRuntimeFactory(mapper),
                new PiResultParser(mapper, new SimpleMeterRegistry()),
                new ReviewSandboxDefaults(IMAGE, 1),
                new PracticeReviewProperties(5, samplingTemperature, 12, 16000, 342_000, Duration.ofMinutes(10)));
    }

    @Test
    void carriesTheSamplingTemperatureOnlyWhenTheOperatorSetOne() {
        assertThat(adapter.buildSandboxSpec(proxyRequest()).environment())
                .doesNotContainKey(PracticePiAdapter.SAMPLING_TEMPERATURE_ENV);
        assertThat(adapter(0.2).buildSandboxSpec(proxyRequest()).environment())
                .containsEntry(PracticePiAdapter.SAMPLING_TEMPERATURE_ENV, "0.2");
    }

    private PracticeAgentRequest proxyRequest() {
        return new PracticeAgentRequest(
                "azure-openai-responses", "gpt-5.4-mini", null, null, null, "job-token-123", 600, false, 3);
    }

    @Test
    void shouldSendNoProviderAndZeroSessionsForPrograms() {
        var spec = adapter.buildSandboxSpec(
                new PracticeAgentRequest(null, null, null, null, null, "token", 600, false, 0));
        assertThat(spec.environment()).containsEntry(PracticePiAdapter.SESSION_LIMIT_ENV, "0");
        assertThat(spec.inputFiles())
                .doesNotContainKeys(
                        SandboxLayout.PROVIDER_CONFIG_FILENAME, SandboxLayout.PI_AGENT_PREFIX + "settings.json");
    }

    @ParameterizedTest
    @CsvSource({",model,0", "protocol,,0", ",,1", "protocol,model,0"})
    void shouldRejectAnIncompleteModelOrWrongSessionLimit(
            @Nullable String protocol, @Nullable String model, int limit) {
        assertThatThrownBy(
                        () -> new PracticeAgentRequest(protocol, model, null, null, null, "token", 600, false, limit))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldHandTheRunnerTheWorkEachPracticeIsOwed() {
        assertThat(adapter.buildSandboxSpec(proxyRequest()).environment())
                .containsEntry(PracticePiAdapter.PRACTICE_MODEL_CALLS_ENV, "12")
                .containsEntry(PracticePiAdapter.PRACTICE_OUTPUT_TOKENS_ENV, "16000")
                .containsEntry(PracticePiAdapter.PRACTICE_INPUT_TOKENS_ENV, "342000")
                .containsEntry(PracticePiAdapter.SESSION_LIMIT_ENV, "3");
    }

    @Test
    void buildsSpecWithImage() {
        var spec = adapter.buildSandboxSpec(proxyRequest());
        assertThat(spec.image()).isEqualTo(IMAGE);
    }

    @Test
    void shouldStageTheResultNormalizerAndNoPracticeScriptStageWhenBuildingTheSpec() {
        var spec = adapter.buildSandboxSpec(proxyRequest());

        assertThat(spec.inputFiles().keySet())
                .contains("pi-change.js", "pi-result-normalize.js", "pi-task-paths.js")
                .doesNotContain("pi-practice-scripts.sh", "pi-practice-scripts.ts", "pi-observation-normalize.ts");
        assertThat(spec.command().getLast()).doesNotContain("pi-practice-scripts");
    }

    @Test
    void shouldLinkTheToolkitAfterTheWritableDirectoriesAndBeforeNodeWhenBuildingTheCommand() {
        String command = adapter.buildSandboxSpec(proxyRequest()).command().getLast();
        String link = "ln -sfn /opt/practice-scripts/lib /workspace/work/practice-scripts/lib";

        assertThat(command).contains("mkdir -p /workspace/work/practice-scripts/ && " + link + " && ");
        assertThat(command.indexOf(link)).isGreaterThan(command.indexOf("mkdir -p " + SandboxLayout.PI_AGENT_DIR));
        assertThat(command.indexOf(link)).isLessThan(command.indexOf("node "));
        assertThat(command.indexOf("node ")).isLessThan(command.indexOf(SandboxLayout.RUNNER_SCRIPT_FILENAME));
    }

    @Test
    void shouldGiveTheRunnerOneTokenWhenBuildingTheSpec() {
        var spec = adapter.buildSandboxSpec(proxyRequest());

        assertThat(spec.environment()).doesNotContainKey("PRACTICE_SCRIPT_PROXY_TOKEN");
        assertThat(spec.command().getLast()).doesNotContain("PRACTICE_SCRIPT_PROXY_TOKEN");
    }

    @Test
    void shouldLeaveTheRunnerABudgetWhenTheTimeoutIsTheFloor() {
        PracticeAgentRequest request = new PracticeAgentRequest(
                "openai-completions",
                "m",
                null,
                null,
                null,
                "job-token-123",
                PiRuntimeFactory.MIN_TIMEOUT_SECONDS,
                false,
                1);

        assertThat(Long.parseLong(
                        adapter.buildSandboxSpec(request).environment().get("AGENT_BUDGET_MS")))
                .isPositive();
    }

    @ParameterizedTest
    @CsvSource({"600, 540000", "3600, 3540000", "120, 60000"})
    void shouldGiveTheRunnerTheWholeTimeoutLessTheShutdownBufferWhenBuildingTheSpec(
            int timeoutSeconds, long expectedBudgetMs) {
        PracticeAgentRequest request = new PracticeAgentRequest(
                "openai-completions", "m", null, null, null, "job-token-123", timeoutSeconds, false, 1);

        long budgetMs =
                Long.parseLong(adapter.buildSandboxSpec(request).environment().get("AGENT_BUDGET_MS"));

        assertThat(budgetMs).isEqualTo(expectedBudgetMs);
    }

    @Test
    void shouldGiveTheSandboxTheJobTokenAsItsGatewayCredential() {
        assertThat(adapter.buildSandboxSpec(proxyRequest()).gatewayToken()).isEqualTo("job-token-123");
    }

    @Test
    void doesNotInjectPromptFile() {
        var spec = adapter.buildSandboxSpec(proxyRequest());
        assertThat(spec.inputFiles()).doesNotContainKey(".prompt");
    }

    @Test
    void buildsWithCapabilityFields() {
        PracticeAgentRequest request = new PracticeAgentRequest(
                "openai-completions",
                "gpt-oss-120b",
                131072,
                4096,
                ReasoningEffort.MEDIUM,
                "job-token-123",
                600,
                false,
                1);

        var spec = adapter.buildSandboxSpec(request);

        assertThat(spec.image()).isEqualTo(IMAGE);
        assertThat(spec.gatewayToken()).isEqualTo("job-token-123");
    }
}
