package de.tum.cit.aet.hephaestus.aimodels.agent.proxy;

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

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.ResolvedLlmModel;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.MentorReviewRouteAdapter;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The mentor's in-process model call: what it bills, what it sends, and what it reads back. */
@Tag("unit")
class MentorReviewCallAdapterTest {
    private static final long WORKSPACE = 3L;
    private static final UUID ATTEMPT = UUID.fromString("2d0b4f8e-5a3c-4f3b-9a51-0c7d6e9f1b22");
    private static final Instant DEADLINE = Instant.parse("2026-12-06T10:10:00Z");
    private static final FrozenRoute ROUTE = FrozenRoute.workspace(WORKSPACE, ModelCatalog.WORKSPACE, 11L, 12L);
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
            List.of(),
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

    /**
     * An answer that the provider stopped at the output limit is cut, in each protocol's words, even when it holds a
     * tool call: the call's arguments can end mid-object.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "ANTHROPIC_MESSAGES | {\"stop_reason\":\"max_tokens\",\"content\":[{\"type\":\"tool_use\",\"name\":\"check_package\",\"input\":{}}]}",
                "OPENAI_RESPONSES | {\"status\":\"incomplete\",\"incomplete_details\":{\"reason\":\"max_output_tokens\"},\"output\":[]}",
                "OPENAI_COMPLETIONS | {\"choices\":[{\"finish_reason\":\"length\",\"message\":{\"tool_calls\":[{\"function\":{\"name\":\"check_package\",\"arguments\":\"{\\\"a\\\":\"}}]}}]}"
            })
    void shouldReadAnAnswerStoppedAtTheOutputLimitAsCut(LlmApiProtocol protocol, String answer) {
        routed(protocol, true);
        doReturn(ResponseEntity.ok(answer)).when(proxy).serve(any(), eq(protocol), isNull(), any(), any(), isNull());

        assertThat(gateway.ask(call())).isEqualTo(new ReviewModelCalls.Answer.Cut());
    }

    /**
     * A lean call asks for no reasoning when an admin set the model's effort, on the protocol's own field. The output
     * limit stays the model's.
     */
    @ParameterizedTest
    @CsvSource({
        "OPENAI_COMPLETIONS, HIGH, /reasoning_effort, none",
        "OPENAI_COMPLETIONS, MINIMAL, /reasoning_effort, none",
        "OPENAI_RESPONSES, XHIGH, /reasoning/effort, none",
    })
    void shouldAskForNoReasoningOnALeanCall(
            LlmApiProtocol protocol, ReasoningEffort effort, String field, String expected) {
        routed(protocol, true, effort);
        doReturn(ResponseEntity.ok("{}")).when(proxy).serve(any(), eq(protocol), isNull(), any(), any(), isNull());

        gateway.ask(call(true));

        var routing = ArgumentCaptor.forClass(ProxyRouting.class);
        var body = ArgumentCaptor.forClass(byte[].class);
        verify(proxy).serve(routing.capture(), any(), isNull(), any(), body.capture(), isNull());
        assertThat(mapper.readTree(body.getValue()).at(field).asString()).isEqualTo(expected);
        assertThat(routing.getValue().outputLimit()).isEqualTo(2_048L);
    }

    /**
     * With "Provider default", at the effort none already, or on the Messages API, no effort of the call lowers the
     * model's reasoning: a lean call would be cut the same way, so it answers cut and makes no call.
     */
    @ParameterizedTest
    @CsvSource({
        "OPENAI_COMPLETIONS, ",
        "OPENAI_RESPONSES, ",
        "OPENAI_COMPLETIONS, NONE",
        "OPENAI_RESPONSES, NONE",
        "ANTHROPIC_MESSAGES, HIGH"
    })
    void shouldMakeNoLeanCallWhenNoEffortLowersTheReasoning(LlmApiProtocol protocol, @Nullable ReasoningEffort effort) {
        routed(protocol, true, effort);

        assertThat(gateway.ask(call(true))).isEqualTo(new ReviewModelCalls.Answer.Cut());
        verifyNoInteractions(proxy);
    }

    /**
     * The provider request is the prompt and nothing else: every text in it is one of the prompt's own texts or a word of
     * the protocol, and the tool's schema is the prompt's. So what the prompt leaves out, such as an account's advice,
     * memory, goal or conversation, never reaches the provider (ADR 0160).
     */
    @ParameterizedTest
    @EnumSource(
            value = LlmApiProtocol.class,
            names = {"ANTHROPIC_MESSAGES", "OPENAI_RESPONSES", "OPENAI_COMPLETIONS"})
    void shouldSendOnlyThePromptsTextToTheProvider(LlmApiProtocol protocol) {
        var body = mapper.readTree(mapper.writeValueAsBytes(gateway.body(protocol, PROMPT, true, null)));
        var texts = new ArrayList<String>();
        var schemas = new ArrayList<JsonNode>();
        collect(body, texts, schemas);

        assertThat(texts)
                .isNotEmpty()
                .allMatch(text -> Set.of(
                                PROMPT.system(),
                                PROMPT.input(),
                                PROMPT.toolName(),
                                PROMPT.toolDescription(),
                                "mentor",
                                "system",
                                "user",
                                "tool",
                                "function")
                        .contains(text));
        assertThat(schemas).singleElement().isEqualTo(mapper.readTree(PROMPT.toolParameters()));
    }

    private static void collect(JsonNode node, List<String> texts, List<JsonNode> schemas) {
        if (node.isString()) texts.add(node.asString());
        else if (node.isArray()) for (JsonNode item : node) collect(item, texts, schemas);
        else if (node.isObject())
            for (var property : node.properties()) {
                if (property.getKey().equals("input_schema")
                        || property.getKey().equals("parameters")) schemas.add(property.getValue());
                else collect(property.getValue(), texts, schemas);
            }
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
                .doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, AttemptCallGuard.ATTEMPT_WORK_SPENT))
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
        return call(false);
    }

    private static ReviewModelCalls.Call call(boolean lean) {
        return new ReviewModelCalls.Call(ATTEMPT, 4L, DEADLINE, SCOPE, ROUTE, REVIEW, PROMPT, lean);
    }
}
