package de.tum.cit.aet.hephaestus.workflows.proxy;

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

import de.tum.cit.aet.hephaestus.workflows.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.workflows.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.workflows.catalog.ReasoningEffort;
import de.tum.cit.aet.hephaestus.workflows.catalog.ResolvedLlmModel;
import de.tum.cit.aet.hephaestus.workflows.config.ModelAssignmentLimits;
import de.tum.cit.aet.hephaestus.workflows.config.RunModelRouteReader;
import de.tum.cit.aet.hephaestus.workflows.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.workflows.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.workflows.run.model.RunModelCalls;
import de.tum.cit.aet.hephaestus.workflows.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.workflows.run.personal.PersonalRoute;
import de.tum.cit.aet.hephaestus.workflows.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.workflows.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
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
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The mentor's in-process model call: what it bills, what it sends, and what it reads back, for a review and for a
 * person's own question.
 */
@Tag("unit")
class RunModelCallsAdapterTest {
    private static final long WORKSPACE = 3L;
    private static final UUID ATTEMPT = UUID.fromString("2d0b4f8e-5a3c-4f3b-9a51-0c7d6e9f1b22");
    private static final Instant DEADLINE = Instant.parse("2026-12-06T10:10:00Z");
    private static final UUID REVIEW = UUID.fromString("8a3f0f4c-7d0e-4c55-9d43-1b2d9f2f4a10");
    /** The session of the review that the call sends, which the gateway passes on to the attempt's fence unread. */
    private static final String PART = "WORK_PLACE";

    private static final ModelRoute ROUTE = new ModelRoute(
            WORKSPACE,
            5L,
            UsageFundingSource.WORKSPACE,
            DataHandlingTier.IN_HOUSE,
            new ModelTarget(UsageFundingSource.WORKSPACE, 12L, 11L, WORKSPACE));
    private static final RunModelCalls.Prompt PROMPT = new RunModelCalls.Prompt(
            "You review work.", "The work.", "check_package", "Check the complete draft.", "{\"type\":\"object\"}");

    /** The route that personal admission froze: a model of the instance, its price row, and its limits then. */
    private static final PersonalRoute PERSONAL_ROUTE =
            new PersonalRoute(7L, 21L, 22L, DataHandlingTier.CLOUD, 23L, 100_000, 4_000);

    private static final PersonalAttemptCredential CREDENTIAL =
            new PersonalAttemptCredential(7L, ATTEMPT, 2L, UUID.randomUUID(), PERSONAL_ROUTE);

    private final LlmProxyService proxy = mock(LlmProxyService.class);
    private final RunModelRouteReader routes = mock(RunModelRouteReader.class);
    private final JsonMapper mapper = new JsonMapper();
    private final RunModelCallsAdapter gateway = new RunModelCallsAdapter(proxy, routes, mapper);

    /** A route whose assignment or model changed since the caller read it is refused with no call. */
    @Test
    void shouldCallNothingWhenTheRouteNoLongerNamesItsModel() {
        when(routes.read(ROUTE)).thenReturn(Optional.empty());

        assertThat(gateway.ask(call())).isEqualTo(new RunModelCalls.Answer.Refused("ROUTE_CHANGED", true));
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
                .isEqualTo(new RunModelCalls.Answer.Called("{\"summary\":\"ok\"}", "upstream-model"));

        var routing = ArgumentCaptor.forClass(ProxyRouting.class);
        var body = ArgumentCaptor.forClass(byte[].class);
        verify(proxy).serve(routing.capture(), any(), isNull(), any(), body.capture(), isNull());
        assertThat(routing.getValue().attempt())
                .isEqualTo(new ProxyRouting.BilledAttempt(UsageSourceType.MENTOR_ATTEMPT, ATTEMPT, 4, null, WORKSPACE));
        assertThat(routing.getValue().workDeadline()).isEqualTo(DEADLINE);
        assertThat(routing.getValue().workspaceId()).isEqualTo(WORKSPACE);
        assertThat(routing.getValue().connectionScope()).isEqualTo(UsageFundingSource.WORKSPACE);
        assertThat(routing.getValue().outputLimit()).isEqualTo(2_048L);
        assertThat(routing.getValue().part()).isEqualTo(PART);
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
        assertThat(RunModelCallsAdapter.arguments(protocol, mapper.readTree(answer), "check_package"))
                .isEqualTo("{\"a\":1}");
        assertThat(RunModelCallsAdapter.arguments(protocol, mapper.readTree(answer), "another_tool"))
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

        assertThat(gateway.ask(call())).isEqualTo(new RunModelCalls.Answer.NoCall());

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

        assertThat(gateway.ask(call())).isEqualTo(new RunModelCalls.Answer.Cut());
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

        assertThat(gateway.ask(call(true))).isEqualTo(new RunModelCalls.Answer.Cut());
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

    /** A refusal names its rule; a conflict or forbidden call ended the attempt's right to call, a busy pool did not. A call without an
     * answer passes too, but apart from the others, because the provider can bill it.
     */
    @Test
    void shouldReportTheProxysRefusal() {
        routed(LlmApiProtocol.OPENAI_COMPLETIONS, false);
        doReturn(ResponseEntity.status(409)
                        .header(LlmProxyService.REFUSAL_HEADER, "ATTEMPT_ENDED")
                        .body("ended"))
                .doReturn(ResponseEntity.status(503)
                        .header(LlmProxyService.REFUSAL_HEADER, "CAPACITY")
                        .body("busy"))
                .doReturn(ResponseEntity.status(504)
                        .header(LlmProxyService.UNANSWERED_HEADER, "true")
                        .body("stalled"))
                .doReturn(ResponseEntity.ok("{\"choices\":[{\"message\":{\"content\":\"No tool.\"}}]}"))
                .when(proxy)
                .serve(any(), any(), isNull(), any(), any(), isNull());

        assertThat(gateway.ask(call())).isEqualTo(new RunModelCalls.Answer.Refused("ATTEMPT_ENDED", true));
        assertThat(gateway.ask(call())).isEqualTo(new RunModelCalls.Answer.Refused("CAPACITY", false));
        assertThat(gateway.ask(call())).isEqualTo(new RunModelCalls.Answer.Refused("NO_ANSWER", false));
        assertThat(gateway.ask(call())).isEqualTo(new RunModelCalls.Answer.NoCall());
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

        assertThat(gateway.ask(call())).isEqualTo(new RunModelCalls.Answer.Refused("RESPONSE_UNREADABLE", false));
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
        "410, INPUTS_GONE, INPUTS_GONE, true",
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
        assertThat(RunModelCallsAdapter.refused(status, rule))
                .isEqualTo(new RunModelCalls.Answer.Refused(reason, ended));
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
                .isEqualTo(new RunModelCalls.Answer.Refused(RunModelCallsAdapter.REVIEW_UNAVAILABLE, true));
        assertThat(gateway.ask(call()))
                .isEqualTo(new RunModelCalls.Answer.Refused(RunModelCallsAdapter.WORK_SPENT, true));
    }

    /**
     * A person's own question bills its attempt at the lease epoch on the personal purse: no workspace, the instance's
     * connection, the output limit that admission froze, and the credential that the lease check and the dispatch grant
     * read. It sends the same request as a review's call.
     */
    @Test
    void shouldBillAPersonalQuestionToItsAttemptWithoutAWorkspace() {
        personalRouted();
        doReturn(ResponseEntity.ok("{\"choices\":[{\"message\":{\"tool_calls\":[{\"function\":{\"name\":"
                        + "\"check_package\",\"arguments\":\"{\\\"a\\\":1}\"}}]}}]}"))
                .when(proxy)
                .serve(any(), eq(LlmApiProtocol.OPENAI_COMPLETIONS), isNull(), any(), any(), isNull());

        assertThat(gateway.askPersonal(personalCall(DEADLINE)))
                .isEqualTo(new RunModelCalls.Answer.Called("{\"a\":1}", "personal-model"));

        var routing = ArgumentCaptor.forClass(ProxyRouting.class);
        var body = ArgumentCaptor.forClass(byte[].class);
        verify(proxy).serve(routing.capture(), any(), isNull(), any(), body.capture(), isNull());
        assertThat(routing.getValue().attempt())
                .isEqualTo(new ProxyRouting.BilledAttempt(
                        UsageSourceType.PERSONAL_CONVERSATION, ATTEMPT, 2, null, null, null, CREDENTIAL));
        assertThat(routing.getValue().attempt().epoch()).isEqualTo(2);
        assertThat(routing.getValue().workspaceId()).isNull();
        assertThat(routing.getValue().connectionScope()).isEqualTo(UsageFundingSource.INSTANCE);
        assertThat(routing.getValue().connectionId()).isEqualTo(22L);
        assertThat(routing.getValue().modelId()).isEqualTo(21L);
        assertThat(routing.getValue().outputLimit())
                .as("the frozen limit, not the model's now")
                .isEqualTo(4_000L);
        assertThat(routing.getValue().workDeadline()).isEqualTo(DEADLINE);
        assertThat(mapper.readTree(body.getValue()))
                .isEqualTo(mapper.readTree(
                        mapper.writeValueAsBytes(gateway.body(LlmApiProtocol.OPENAI_COMPLETIONS, PROMPT, true, null))));
    }

    /** A lease longer than the call ceiling ends the call by the ceiling, before the ledger recovers its open row. */
    @Test
    void shouldEndAPersonalCallByTheCallCeilingWhenTheLeaseRunsLonger() {
        personalRouted();
        doReturn(ResponseEntity.ok("{}")).when(proxy).serve(any(), any(), isNull(), any(), any(), isNull());

        Instant before = Instant.now();
        gateway.askPersonal(personalCall(before.plus(Duration.ofDays(1))));

        var routing = ArgumentCaptor.forClass(ProxyRouting.class);
        verify(proxy).serve(routing.capture(), any(), isNull(), any(), any(), isNull());
        assertThat(routing.getValue().workDeadline())
                .isAfterOrEqualTo(before.plus(ModelAssignmentLimits.CONVERSATION_CALL_CEILING))
                .isBeforeOrEqualTo(Instant.now().plus(ModelAssignmentLimits.CONVERSATION_CALL_CEILING));
    }

    /** The dispatch grant's refusal names the grant's reason, and the attempt may not call on this claim again. */
    @Test
    void shouldNameTheGrantsReasonWhenTheDispatchGrantRefusesAPersonalCall() {
        personalRouted();
        doReturn(ResponseEntity.status(403)
                        .header(LlmProxyService.REFUSAL_HEADER, ProxyRefusal.PERSONAL_NOT_GRANTED.name())
                        .body("CAPACITY"))
                .when(proxy)
                .serve(any(), any(), isNull(), any(), any(), isNull());

        assertThat(gateway.askPersonal(personalCall(DEADLINE)))
                .isEqualTo(new RunModelCalls.Answer.Refused(RunModelCalls.PERSONAL_GRANT + "CAPACITY", true));
    }

    /** A personal model that is disabled or gone is refused with no call. */
    @Test
    void shouldCallNothingWhenThePersonalModelIsGone() {
        when(routes.readPersonal(PERSONAL_ROUTE)).thenReturn(Optional.empty());

        assertThat(gateway.askPersonal(personalCall(DEADLINE)))
                .isEqualTo(new RunModelCalls.Answer.Refused("ROUTE_CHANGED", true));
        verifyNoInteractions(proxy);
    }

    /** A lease epoch that the ledger cannot keep is no lease that a call may bill. */
    @Test
    void shouldCallNothingForALeaseEpochThatTheLedgerCannotKeep() {
        var credential = new PersonalAttemptCredential(
                7L, ATTEMPT, Integer.MAX_VALUE + 1L, CREDENTIAL.leaseToken(), PERSONAL_ROUTE);

        assertThat(gateway.askPersonal(new RunModelCalls.PersonalCall(credential, DEADLINE, PROMPT, false)))
                .isEqualTo(new RunModelCalls.Answer.Refused(ProxyRefusal.ATTEMPT_ENDED.name(), true));
        verifyNoInteractions(proxy, routes);
    }

    private void personalRouted() {
        when(routes.readPersonal(PERSONAL_ROUTE))
                .thenReturn(Optional.of(new RunModelRouteReader.Routed(
                        new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 22L, 21L, null),
                        new ResolvedLlmModel(
                                "https://models.invalid",
                                LlmApiProtocol.OPENAI_COMPLETIONS.wire(),
                                "personal-model",
                                32_000,
                                2_048,
                                null,
                                true))));
    }

    private static RunModelCalls.PersonalCall personalCall(Instant deadline) {
        return new RunModelCalls.PersonalCall(CREDENTIAL, deadline, PROMPT, false);
    }

    private void routed(LlmApiProtocol protocol, boolean forced) {
        routed(protocol, forced, null);
    }

    private void routed(LlmApiProtocol protocol, boolean forced, @Nullable ReasoningEffort effort) {
        when(routes.read(ROUTE))
                .thenReturn(Optional.of(new RunModelRouteReader.Routed(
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

    private static RunModelCalls.Call call() {
        return call(false);
    }

    private static RunModelCalls.Call call(boolean lean) {
        return new RunModelCalls.Call(ATTEMPT, 4L, REVIEW, DEADLINE, ROUTE, PROMPT, PART, lean);
    }
}
