package de.tum.cit.aet.hephaestus.aimodels.agent.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.agent.proxy.LlmModelProbeGateway;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class LlmModelCapabilityProbeTest extends BaseUnitTest {
    private static final LlmModelResolver.ConnectionRef MODEL =
            new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 1L, 2L, null);
    private final ArrayDeque<LlmModelProbeGateway.Answer> answers = new ArrayDeque<>();
    private final List<ObjectNode> requests = new ArrayList<>();
    private final ObjectMapper mapper = new ObjectMapper();

    private LlmModelCapabilityProbe enabledProbe() {
        var gateway = mock(LlmModelProbeGateway.class);
        when(gateway.call(any(), any(), any(), any())).thenAnswer(call -> {
            requests.add(call.getArgument(3, ObjectNode.class));
            return answers.removeFirst();
        });
        var beans = new StaticListableBeanFactory();
        beans.addBean("gateway", gateway);
        return new LlmModelCapabilityProbe(beans.getBeanProvider(LlmModelProbeGateway.class), mapper);
    }

    private static LlmProbeTarget target(LlmApiProtocol protocol) {
        return new LlmProbeTarget("https://model.invalid/v1", LlmAuthMode.BEARER, "test-key", protocol);
    }

    @ParameterizedTest
    @EnumSource(
            value = LlmApiProtocol.class,
            names = {"ANTHROPIC_MESSAGES", "OPENAI_RESPONSES", "OPENAI_COMPLETIONS"})
    void shouldEstablishForcedToolChoiceFromActualToolCallsForOpaqueAliases(LlmApiProtocol protocol) {
        var probe = enabledProbe();
        answers.add(new LlmModelProbeGateway.Answer(200, "{}"));
        String answer = switch (protocol) {
            case ANTHROPIC_MESSAGES -> "{\"content\":[{\"type\":\"tool_use\",\"name\":\"probe\"}]}";
            case OPENAI_RESPONSES -> "{\"output\":[{\"type\":\"function_call\",\"name\":\"probe\"}]}";
            default -> "{\"choices\":[{\"message\":{\"tool_calls\":[{\"function\":{\"name\":\"probe\"}}]}}]}";
        };
        answers.add(new LlmModelProbeGateway.Answer(200, answer));

        var result = probe.probe(MODEL, target(protocol), "review-alias");
        assertThat(result.forcedToolChoice()).isTrue();
        assertThat(result.error()).isNull();
        assertThat(requests).hasSize(2);
        assertThat(requests.get(1).path("model").asString()).isEqualTo("review-alias");
        String limit = switch (protocol) {
            case ANTHROPIC_MESSAGES -> "max_tokens";
            case OPENAI_RESPONSES -> "max_output_tokens";
            default -> "max_completion_tokens";
        };
        assertThat(requests.get(1).path(limit).asInt()).isEqualTo(LlmModelProbeGateway.MAX_OUTPUT_TOKENS);
    }

    @Test
    void shouldRecordUnsupportedOnlyAfterTheSameModelAcceptsAuto() {
        var probe = enabledProbe();
        answers.add(new LlmModelProbeGateway.Answer(200, "{}"));
        answers.add(new LlmModelProbeGateway.Answer(400, "{}"));
        var result = probe.probe(MODEL, target(LlmApiProtocol.ANTHROPIC_MESSAGES), "alias");
        assertThat(result.forcedToolChoice()).isFalse();
        assertThat(result.error()).isNull();
    }

    @Test
    void shouldLeaveCapabilityUnknownAndNameAnAuthErrorWhenTheCredentialFails() {
        var probe = enabledProbe();
        answers.add(new LlmModelProbeGateway.Answer(401, "{\"error\":\"bad key sk-secret\"}"));
        var result = probe.probe(MODEL, target(LlmApiProtocol.ANTHROPIC_MESSAGES), "alias");
        assertThat(result.forcedToolChoice()).isNull();
        assertThat(result.error()).isEqualTo(ToolChoiceTestError.AUTH);
        assertThat(requests).hasSize(1);
    }

    @Test
    void shouldLeaveCapabilityUnknownWhenTheProviderFailsOrIgnoresForcedChoice() {
        var probe = enabledProbe();
        answers.add(new LlmModelProbeGateway.Answer(200, "{}"));
        answers.add(new LlmModelProbeGateway.Answer(503, "{}"));
        var failed = probe.probe(MODEL, target(LlmApiProtocol.OPENAI_RESPONSES), "alias");
        assertThat(failed.forcedToolChoice()).isNull();
        assertThat(failed.error()).isEqualTo(ToolChoiceTestError.PROVIDER_ERROR);
        answers.add(new LlmModelProbeGateway.Answer(200, "{}"));
        answers.add(new LlmModelProbeGateway.Answer(200, "{}"));
        var ignored = probe.probe(MODEL, target(LlmApiProtocol.OPENAI_RESPONSES), "alias");
        assertThat(ignored.forcedToolChoice()).isNull();
        assertThat(ignored.error()).isEqualTo(ToolChoiceTestError.NO_CALL);
    }

    @Test
    void shouldNameATimeoutWhenTheProviderStallsOrTheCallTimesOut() {
        var probe = enabledProbe();
        answers.add(new LlmModelProbeGateway.Answer(504, "{}"));
        assertThat(probe.probe(MODEL, target(LlmApiProtocol.OPENAI_COMPLETIONS), "alias")
                        .error())
                .isEqualTo(ToolChoiceTestError.TIMEOUT);

        var gateway = mock(LlmModelProbeGateway.class);
        when(gateway.call(any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("blocked", new TimeoutException("no answer")));
        var beans = new StaticListableBeanFactory();
        beans.addBean("gateway", gateway);
        var timingOut = new LlmModelCapabilityProbe(beans.getBeanProvider(LlmModelProbeGateway.class), mapper);
        var result = timingOut.probe(MODEL, target(LlmApiProtocol.OPENAI_COMPLETIONS), "alias");
        assertThat(result.forcedToolChoice()).isNull();
        assertThat(result.error()).isEqualTo(ToolChoiceTestError.TIMEOUT);
    }

    @Test
    void shouldNotRecordUnsupportedWhenTheProxyRefusesTheForcedCall() {
        var probe = enabledProbe();
        answers.add(new LlmModelProbeGateway.Answer(200, "{}"));
        answers.add(new LlmModelProbeGateway.Answer(429, "budget reached", "BUDGET"));
        var result = probe.probe(MODEL, target(LlmApiProtocol.OPENAI_COMPLETIONS), "alias");
        assertThat(result.forcedToolChoice()).isNull();
        assertThat(result.error()).isEqualTo(ToolChoiceTestError.BUDGET);

        answers.add(new LlmModelProbeGateway.Answer(400, "bad request", "NOT_STREAMED"));
        var refused = probe.probe(MODEL, target(LlmApiProtocol.OPENAI_COMPLETIONS), "alias");
        assertThat(refused.forcedToolChoice()).isNull();
        assertThat(refused.error()).isEqualTo(ToolChoiceTestError.PROBE_UNAVAILABLE);
    }

    @Test
    void shouldLeaveCapabilityUnknownWhenTheAgentRuntimeIsOff() {
        var beans = new StaticListableBeanFactory();
        var disabled = new LlmModelCapabilityProbe(beans.getBeanProvider(LlmModelProbeGateway.class), mapper);
        var result = disabled.probe(MODEL, target(LlmApiProtocol.OPENAI_COMPLETIONS), "alias");
        assertThat(result.forcedToolChoice()).isNull();
        assertThat(result.error()).isEqualTo(ToolChoiceTestError.PROBE_UNAVAILABLE);
        assertThat(disabled.refusal(MODEL)).isEqualTo("AGENT_RUNTIME_OFF");
    }
}
