package de.tum.cit.aet.hephaestus.agent.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.agent.catalog.ResolvedLlmModel;
import de.tum.cit.aet.hephaestus.agent.config.MentorReviewRouteAdapter;
import de.tum.cit.aet.hephaestus.agent.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.agent.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.json.JsonMapper;

/** The mentor's in-process model call: what it bills, what it sends, and what it reads back. */
@Tag("unit")
class MentorReviewCallAdapterTest {
    private static final long WORKSPACE = 3L;
    private static final UUID ATTEMPT = UUID.fromString("2d0b4f8e-5a3c-4f3b-9a51-0c7d6e9f1b22");
    private static final Instant DEADLINE = Instant.parse("2026-12-06T10:10:00Z");
    private static final FrozenRoute ROUTE = FrozenRoute.workspace(WORKSPACE, 11L, 12L);
    private static final SealedReviewRef REVIEW = new SealedReviewRef(
            WORKSPACE, UUID.fromString("8a3f0f4c-7d0e-4c55-9d43-1b2d9f2f4a10"), UUID.randomUUID(), "admission");
    private static final ReviewScope SCOPE = new ReviewScope.Personal(7L);
    private static final WorkPlaceCompositions.Prompt PROMPT = new WorkPlaceCompositions.Prompt(
            "You review work.",
            "The work.",
            "check_package",
            "Check the complete draft.",
            "{\"type\":\"object\"}",
            "digest",
            "[]",
            null,
            DEADLINE);

    private final LlmProxyService proxy = mock(LlmProxyService.class);
    private final MentorReviewRouteAdapter routes = mock(MentorReviewRouteAdapter.class);
    private final JsonMapper mapper = new JsonMapper();
    private final MentorReviewCallAdapter gateway = new MentorReviewCallAdapter(proxy, routes, mapper);

    /**
     * A route that moved since the attempt froze it, or a team review whose model is not the course-approved one, is
     * refused with no call.
     */
    @Test
    void shouldCallNothingWhenTheRouteNoLongerRoutesToTheFrozenModel() {
        when(routes.current(SCOPE, REVIEW, ROUTE)).thenReturn(Optional.empty());

        assertThat(gateway.ask(call())).isEqualTo(new ReviewModelCalls.Answer.Refused("ROUTE_CHANGED", true));
        verifyNoInteractions(proxy);
    }

    /** The call bills the attempt at its lease epoch, ends by the lease, and is capped at the model's output limit. */
    @Test
    void shouldBillTheAttemptAndReadTheToolCall() {
        routed(LlmApiProtocol.ANTHROPIC_MESSAGES, true);
        doReturn(ResponseEntity.ok("""
                        {"content":[{"type":"text","text":"Here."},
                        {"type":"tool_use","name":"check_package","input":{"summary":"ok"}}]}"""))
                .when(proxy)
                .serve(any(), eq(LlmApiProtocol.ANTHROPIC_MESSAGES), isNull(), any(), any(), isNull());

        assertThat(gateway.ask(call()))
                .isEqualTo(new ReviewModelCalls.Answer.Called("{\"summary\":\"ok\"}", "upstream-model"));

        var routing = ArgumentCaptor.forClass(ProxyRouting.class);
        var body = ArgumentCaptor.forClass(byte[].class);
        verify(proxy).serve(routing.capture(), any(), isNull(), any(), body.capture(), isNull());
        assertThat(routing.getValue().attempt())
                .isEqualTo(new ProxyRouting.BilledAttempt(UsageSourceType.MENTOR_ATTEMPT, ATTEMPT, 4, null, WORKSPACE));
        assertThat(routing.getValue().workDeadline()).isEqualTo(DEADLINE);
        assertThat(routing.getValue().workspaceId()).isEqualTo(WORKSPACE);
        assertThat(routing.getValue().connectionScope()).isEqualTo(UsageFundingSource.WORKSPACE);
        assertThat(routing.getValue().outputLimit()).isEqualTo(2_048L);
        var sent = mapper.readTree(body.getValue());
        assertThat(sent.path("system").asString()).isEqualTo("You review work.");
        assertThat(sent.path("tool_choice").path("name").asString()).isEqualTo("check_package");
        assertThat(sent.path("stream").isMissingNode()).isTrue();
    }

    /** Each protocol carries the one tool, forced where the model supports it, and its call is read back. */
    @ParameterizedTest
    @EnumSource(
            value = LlmApiProtocol.class,
            names = {"ANTHROPIC_MESSAGES", "OPENAI_RESPONSES", "OPENAI_COMPLETIONS"})
    void shouldSendTheOneToolAndReadItsArgumentsInEveryProtocol(LlmApiProtocol protocol) {
        var forced = mapper.readTree(mapper.writeValueAsBytes(gateway.body(protocol, PROMPT, true)));
        var open = mapper.readTree(mapper.writeValueAsBytes(gateway.body(protocol, PROMPT, false)));
        assertThat(forced.path("tools").size()).isOne();
        assertThat(forced.path("tool_choice").isObject()).isTrue();
        assertThat(open.path("tool_choice").toString()).contains("auto");

        String answer = switch (protocol) {
            case ANTHROPIC_MESSAGES ->
                "{\"content\":[{\"type\":\"tool_use\",\"name\":\"check_package\",\"input\":{\"a\":1}}]}";
            case OPENAI_RESPONSES ->
                "{\"output\":[{\"type\":\"function_call\",\"name\":\"check_package\",\"arguments\":\"{\\\"a\\\":1}\"}]}";
            case OPENAI_COMPLETIONS ->
                "{\"choices\":[{\"message\":{\"tool_calls\":[{\"function\":{\"name\":\"check_package\","
                        + "\"arguments\":\"{\\\"a\\\":1}\"}}]}}]}";
        };
        assertThat(MentorReviewCallAdapter.arguments(protocol, mapper.readTree(answer), "check_package"))
                .isEqualTo("{\"a\":1}");
        assertThat(MentorReviewCallAdapter.arguments(protocol, mapper.readTree(answer), "another_tool"))
                .isNull();
    }

    /** A refusal names its rule; a conflict or forbidden call ended the attempt's right to call, a busy pool did not. */
    @Test
    void shouldReportTheProxysRefusal() {
        routed(LlmApiProtocol.OPENAI_COMPLETIONS, false);
        doReturn(ResponseEntity.status(409)
                        .header(LlmProxyService.REFUSAL_HEADER, "ATTEMPT_ENDED")
                        .body("ended"))
                .doReturn(ResponseEntity.status(503)
                        .header(LlmProxyService.REFUSAL_HEADER, "CAPACITY")
                        .body("busy"))
                .doReturn(ResponseEntity.ok("{\"choices\":[{\"message\":{\"content\":\"No tool.\"}}]}"))
                .when(proxy)
                .serve(any(), any(), isNull(), any(), any(), isNull());

        assertThat(gateway.ask(call())).isEqualTo(new ReviewModelCalls.Answer.Refused("ATTEMPT_ENDED", true));
        assertThat(gateway.ask(call())).isEqualTo(new ReviewModelCalls.Answer.Refused("CAPACITY", false));
        assertThat(gateway.ask(call())).isEqualTo(new ReviewModelCalls.Answer.NoCall());
    }

    private void routed(LlmApiProtocol protocol, boolean forced) {
        when(routes.current(SCOPE, REVIEW, ROUTE))
                .thenReturn(Optional.of(new MentorReviewRouteAdapter.Routed(
                        new LlmModelResolver.ConnectionRef(UsageFundingSource.WORKSPACE, 12L, 11L, WORKSPACE),
                        new ResolvedLlmModel(
                                "https://models.invalid",
                                protocol.wire(),
                                "upstream-model",
                                32_000,
                                2_048,
                                null,
                                forced))));
    }

    private static ReviewModelCalls.Call call() {
        return new ReviewModelCalls.Call(ATTEMPT, 4L, DEADLINE, SCOPE, ROUTE, REVIEW, PROMPT);
    }
}
