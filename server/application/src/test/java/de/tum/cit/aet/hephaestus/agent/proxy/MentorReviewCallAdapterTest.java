package de.tum.cit.aet.hephaestus.agent.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.agent.catalog.ReasoningEffort;
import de.tum.cit.aet.hephaestus.agent.catalog.ResolvedLlmModel;
import de.tum.cit.aet.hephaestus.agent.config.MentorReviewRouteAdapter;
import de.tum.cit.aet.hephaestus.agent.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.agent.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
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
            null);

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
        assertThat(routing.getValue().mentorSession()).isEqualTo(ReviewModelCalls.Session.WORK_PLACE);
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
        var forced = mapper.readTree(mapper.writeValueAsBytes(gateway.body(protocol, PROMPT, true, null)));
        var open = mapper.readTree(mapper.writeValueAsBytes(gateway.body(protocol, PROMPT, false, null)));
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

    /**
     * The model's reasoning effort goes where each OpenAI protocol takes it, in lower case, as a composition's does. The
     * Messages API gets none, and a model with no effort sends no field, so the provider's default holds.
     */
    @ParameterizedTest
    @CsvSource({
        "ANTHROPIC_MESSAGES, HIGH, /reasoning, ",
        "ANTHROPIC_MESSAGES, HIGH, /reasoning_effort, ",
        "ANTHROPIC_MESSAGES, HIGH, /thinking, ",
        "OPENAI_RESPONSES, HIGH, /reasoning/effort, high",
        "OPENAI_RESPONSES, NONE, /reasoning/effort, none",
        "OPENAI_RESPONSES, HIGH, /reasoning_effort, ",
        "OPENAI_COMPLETIONS, XHIGH, /reasoning_effort, xhigh",
        "OPENAI_COMPLETIONS, MINIMAL, /reasoning_effort, minimal",
        "OPENAI_COMPLETIONS, HIGH, /reasoning, ",
    })
    void shouldSendTheModelsReasoningEffortWhereTheProtocolTakesIt(
            LlmApiProtocol protocol, ReasoningEffort effort, String field, @Nullable String expected) {
        for (boolean forced : new boolean[] {true, false}) {
            var sent = mapper.readTree(mapper.writeValueAsBytes(gateway.body(protocol, PROMPT, forced, effort)));
            if (expected == null) assertThat(sent.at(field).isMissingNode()).isTrue();
            else assertThat(sent.at(field).asString()).isEqualTo(expected);
            var unset = mapper.readTree(mapper.writeValueAsBytes(gateway.body(protocol, PROMPT, forced, null)));
            assertThat(unset.has("reasoning")).isFalse();
            assertThat(unset.has("reasoning_effort")).isFalse();
        }
    }

    /** The effort sent is the one that the route's model has now, the same model that the call is billed to. */
    @Test
    void shouldSendTheRoutedModelsReasoningEffort() {
        routed(LlmApiProtocol.OPENAI_RESPONSES, true, ReasoningEffort.MEDIUM);
        doReturn(ResponseEntity.ok("{\"output\":[]}"))
                .when(proxy)
                .serve(any(), eq(LlmApiProtocol.OPENAI_RESPONSES), isNull(), any(), any(), isNull());

        assertThat(gateway.ask(call())).isEqualTo(new ReviewModelCalls.Answer.NoCall());

        var body = ArgumentCaptor.forClass(byte[].class);
        verify(proxy).serve(any(), any(), isNull(), any(), body.capture(), isNull());
        assertThat(mapper.readTree(body.getValue()).at("/reasoning/effort").asString())
                .isEqualTo("medium");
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

    /**
     * A 200 whose body is no JSON object is the provider's fault: a refusal that passes, not a failure of the runner
     * and not an answer without a call. An empty body is one, and Jackson reads it without an exception.
     */
    @ParameterizedTest
    @ValueSource(strings = {"{\"choices\":[{", "", "null", "[]"})
    void shouldRefuseAnAnswerThatIsNoJsonObject(String body) {
        routed(LlmApiProtocol.OPENAI_COMPLETIONS, false);
        doReturn(ResponseEntity.ok(body.getBytes(StandardCharsets.UTF_8)))
                .when(proxy)
                .serve(any(), any(), isNull(), any(), any(), isNull());

        assertThat(gateway.ask(call())).isEqualTo(new ReviewModelCalls.Answer.Refused("RESPONSE_UNREADABLE", false));
    }

    /**
     * A refusal that a later claim would meet again ends the attempt with its rule: the budget, a policy, a provider's
     * client error. Capacity, a timeout, a rate limit and a server error pass, so a later claim asks again.
     */
    @ParameterizedTest
    @CsvSource({
        "429, BUDGET, BUDGET, true",
        "429, BUDGET_HELD, BUDGET_HELD, false",
        "403, AI_CHOICE, AI_CHOICE, true",
        "403, WORK_TIME, WORK_TIME, true",
        "409, TEAM_AI_NOT_PERMITTED, TEAM_AI_NOT_PERMITTED, true",
        "503, CAPACITY, CAPACITY, false",
        "429, CALLS_IN_FLIGHT, CALLS_IN_FLIGHT, false",
        "503, CONTEXT_BUSY, CONTEXT_BUSY, false",
        "400, , STATUS_400, true",
        "401, , STATUS_401, true",
        "408, , STATUS_408, false",
        "429, , STATUS_429, false",
        "502, , STATUS_502, false",
        "503, , STATUS_503, false"
    })
    void shouldEndTheAttemptOnlyForARefusalThatALaterClaimWouldMeetAgain(
            int status, @Nullable String rule, String reason, boolean ended) {
        assertThat(MentorReviewCallAdapter.refused(status, rule))
                .isEqualTo(new ReviewModelCalls.Answer.Refused(reason, ended));
    }

    /** The call guard's refusal comes as an exception: it ends the attempt with the guard's reason, not the runner. */
    @Test
    void shouldEndTheAttemptWhenTheCallGuardRefuses() {
        routed(LlmApiProtocol.OPENAI_COMPLETIONS, false);
        doThrow(new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED, "no review"))
                .doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, ScanCallGuard.ATTEMPT_WORK_SPENT))
                .when(proxy)
                .serve(any(), any(), isNull(), any(), any(), isNull());

        assertThat(gateway.ask(call()))
                .isEqualTo(new ReviewModelCalls.Answer.Refused(MentorReviewCallAdapter.REVIEW_UNAVAILABLE, true));
        assertThat(gateway.ask(call()))
                .isEqualTo(new ReviewModelCalls.Answer.Refused(MentorReviewCallAdapter.WORK_SPENT, true));
    }

    private void routed(LlmApiProtocol protocol, boolean forced) {
        routed(protocol, forced, null);
    }

    private void routed(LlmApiProtocol protocol, boolean forced, @Nullable ReasoningEffort effort) {
        when(routes.current(SCOPE, REVIEW, ROUTE))
                .thenReturn(Optional.of(new MentorReviewRouteAdapter.Routed(
                        new LlmModelResolver.ConnectionRef(UsageFundingSource.WORKSPACE, 12L, 11L, WORKSPACE),
                        new ResolvedLlmModel(
                                "https://models.invalid",
                                protocol.wire(),
                                "upstream-model",
                                32_000,
                                2_048,
                                effort,
                                forced))));
    }

    private static ReviewModelCalls.Call call() {
        return new ReviewModelCalls.Call(ATTEMPT, 4L, DEADLINE, SCOPE, ROUTE, REVIEW, PROMPT);
    }
}
