package de.tum.cit.aet.hephaestus.aimodels.proxy;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.catalog.ReasoningEffort;
import de.tum.cit.aet.hephaestus.agentruns.config.ModelAssignmentLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ProviderOutage;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelCalls;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.config.RunModelRouteReader;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Calls the model for a mentor attempt, in process and without a stream, on the route that the caller read. The call
 * takes every rule of a sandbox's call: the AI choice, the budget, the pool and the ledger row billed to the attempt.
 * A review's call is billed to the workspace ({@link UsageSourceType#MENTOR_ATTEMPT}) inside the attempt's dispatch
 * fence ({@link ProxyRoutingService#sendFence}). A person's own question is billed to the personal purse ({@link
 * UsageSourceType#PERSONAL_CONVERSATION}): the lease check and the dispatch grant decide it ({@link
 * PersonalCallChecks}). Both send the same request and read the same answer.
 */
@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class RunModelCallsAdapter implements RunModelCalls {
    private static final int MAX_RESPONSE_BYTES = 1024 * 1024;

    /** The call guard refused the call: the review is gone, is a scan, or belongs to another workspace. */
    static final String REVIEW_UNAVAILABLE = "REVIEW_UNAVAILABLE";

    /** The attempt has made the most model calls that its lease epoch may take. */
    static final String WORK_SPENT = "WORK_SPENT";

    /** The proxy's rules whose refusal passes: the attempt asks again on a later claim. */
    private static final Set<String> PASSING = Set.of(
            ProxyRefusal.CAPACITY.name(),
            ProxyRefusal.CALLS_IN_FLIGHT.name(),
            ProxyRefusal.CONTEXT_BUSY.name(),
            ProxyRefusal.BUDGET_HELD.name());

    private final LlmProxyService proxy;
    private final RunModelRouteReader routes;
    private final ObjectMapper mapper;

    @Override
    public Answer ask(Call call) {
        var routed = routes.read(call.route()).orElse(null);
        if (routed == null) return new Answer.Refused("ROUTE_CHANGED", true);
        long workspace = call.route().workspaceId();
        return send(
                routed,
                call.prompt(),
                call.lean(),
                protocol -> new ProxyRouting(
                        "mentor-attempt:" + call.attemptId(),
                        protocol.wire(),
                        "",
                        routed.ref().scope(),
                        routed.ref().connectionId(),
                        routed.ref().modelId(),
                        workspace,
                        new ProxyRouting.BilledAttempt(
                                UsageSourceType.MENTOR_ATTEMPT,
                                call.attemptId(),
                                Math.toIntExact(call.leaseEpoch()),
                                null,
                                workspace),
                        call.deadline(),
                        // A model with no limit is refused by the proxy, as a sandbox's call is.
                        ProxyRouting.outputLimitOf(
                                routed.model().contextWindow(), routed.model().maxOutputTokens()),
                        call.part()),
                () -> {
                    MDC.put(StructuredLogKeys.WORKSPACE_ID, Long.toString(workspace));
                    MDC.put(StructuredLogKeys.REVIEW_ID, call.reviewId().toString());
                });
    }

    /**
     * The call ends by the attempt's lease and, at the latest, by the conversation call ceiling, which bounds the open
     * row that the dispatch grant writes: the ledger's recovery never settles a call that still runs. The output limit
     * is the one that admission froze, which the call's bound is priced at.
     */
    @Override
    public Answer askPersonal(PersonalCall call) {
        var credential = call.credential();
        var route = credential.route();
        // The ledger keeps the epoch as an int, as the dispatch grant does.
        if (credential.leaseEpoch() < 0 || credential.leaseEpoch() > Integer.MAX_VALUE)
            return new Answer.Refused(ProxyRefusal.ATTEMPT_ENDED.name(), true);
        var routed = routes.readPersonal(route).orElse(null);
        if (routed == null) return new Answer.Refused("ROUTE_CHANGED", true);
        Instant ceiling = Instant.now().plus(ModelAssignmentLimits.CONVERSATION_CALL_CEILING);
        Instant deadline = call.deadline().isBefore(ceiling) ? call.deadline() : ceiling;
        return send(
                routed,
                call.prompt(),
                call.lean(),
                protocol -> new ProxyRouting(
                        "personal:" + credential.attemptId(),
                        protocol.wire(),
                        "",
                        UsageFundingSource.INSTANCE,
                        route.connectionId(),
                        route.modelId(),
                        null,
                        ProxyRouting.BilledAttempt.ofPersonal(credential),
                        deadline,
                        ProxyRouting.outputLimitOf(route.contextWindowTokens(), route.maxOutputTokens())),
                () -> {});
    }

    /**
     * Sends one request on {@code routed} and reads its answer.
     *
     * @param names puts the call's own log keys
     */
    private Answer send(
            RunModelRouteReader.Routed routed,
            Prompt prompt,
            boolean lean,
            Function<LlmApiProtocol, ProxyRouting> routingFor,
            Runnable names) {
        var protocol = LlmApiProtocol.parse(routed.model().apiProtocol())
                .filter(parsed -> parsed.serves(ModelKind.CHAT))
                .orElse(null);
        if (protocol == null) return new Answer.Refused("PROTOCOL_UNSUPPORTED", true);
        @Nullable ReasoningEffort effort = routed.model().reasoningEffort();
        if (lean) {
            // Only an effort that an admin set lowers a model's reasoning: the Messages API call sends none, and
            // "Provider default" leaves the provider's own. Without one, or at the effort none already, the same call
            // would be cut again.
            if (effort == null || effort == ReasoningEffort.NONE || protocol == LlmApiProtocol.ANTHROPIC_MESSAGES)
                return new Answer.Cut();
            effort = ReasoningEffort.NONE;
        }
        var routing = routingFor.apply(protocol);
        var body = body(protocol, prompt, routed.model().forcedToolChoice(), effort);
        var previous = MDC.getCopyOfContextMap();
        try {
            // The pass may run on a thread that served another owner's work: this call names only its own.
            MDC.remove(StructuredLogKeys.RUN_ID);
            MDC.remove(StructuredLogKeys.RUN_EPOCH);
            MDC.remove(StructuredLogKeys.JOB_ID);
            MDC.remove(StructuredLogKeys.JOB_ATTEMPT);
            MDC.remove(StructuredLogKeys.WORKSPACE_ID);
            MDC.remove(StructuredLogKeys.REVIEW_ID);
            names.run();
            ResponseEntity<?> response;
            try {
                response = Objects.requireNonNull(
                        proxy.serve(routing, protocol, null, new HttpHeaders(), mapper.writeValueAsBytes(body), null));
            } catch (ResponseStatusException guarded) {
                // The call guard refuses by exception, as a sandbox's call hears it over HTTP. Its refusals are final:
                // a spent epoch is 403, and any other says that the attempt answers no review that it may call for.
                return new Answer.Refused(
                        guarded.getStatusCode().value() == HttpStatus.FORBIDDEN.value()
                                ? WORK_SPENT
                                : REVIEW_UNAVAILABLE,
                        true);
            }
            int status = response.getStatusCode().value();
            if (status < 200 || status >= 300) {
                @Nullable String rule = response.getHeaders().getFirst(LlmProxyService.REFUSAL_HEADER);
                // The grant's reason is the body of its refusal, which only this caller reads.
                if (ProxyRefusal.PERSONAL_NOT_GRANTED.name().equals(rule)
                        && response.getBody() instanceof String reason)
                    return new Answer.Refused(PERSONAL_GRANT + reason, true);
                // The call left for the provider, which may bill it: the claim that made it is spent.
                if (response.getHeaders().containsHeader(LlmProxyService.UNANSWERED_HEADER))
                    return new Answer.Refused("NO_ANSWER", false);
                return refused(status, rule);
            }
            byte[] bytes = bytes(response.getBody());
            if (bytes.length > MAX_RESPONSE_BYTES) return new Answer.Refused("RESPONSE_TOO_LARGE", false);
            JsonNode answer;
            try {
                answer = mapper.readTree(bytes);
            } catch (JacksonException malformed) {
                // The provider's fault, as a server error is: a later claim asks again.
                return new Answer.Refused("RESPONSE_UNREADABLE", false);
            }
            // An empty body reads as a missing node, without an exception. No protocol answers with less than an
            // object.
            if (!answer.isObject()) return new Answer.Refused("RESPONSE_UNREADABLE", false);
            // A tool call in a cut answer can be incomplete, so a cut answer never counts as a call.
            if ("length".equals(ModelStopReason.outcome(ModelStopReason.of(answer, protocol)))) return new Answer.Cut();
            @Nullable String arguments = arguments(protocol, answer, prompt.toolName());
            return arguments == null
                    ? new Answer.NoCall()
                    : new Answer.Called(arguments, routed.model().upstreamModelId());
        } finally {
            if (previous == null) MDC.clear();
            else MDC.setContextMap(previous);
        }
    }

    /**
     * What a refused call answers. A refusal that a later claim would meet again ends the attempt now, with the rule
     * that refused it: the budget's measured spend, the person's AI choice, the board review switch, the attempt's work or its
     * lease, or a client error. A refusal that can pass leaves the attempt to a later claim: the gateway's capacity, the
     * budget that the workspace's open calls hold, a timeout, a rate limit, or a server error, the provider's
     * included.
     *
     * @param rule the proxy's rule, from {@link LlmProxyService#REFUSAL_HEADER}; null when the proxy named none
     */
    static Answer.Refused refused(int status, @Nullable String rule) {
        if (rule != null) return new Answer.Refused(rule, !PASSING.contains(rule));
        // The provider answered this status. Only an outage passes: any other answer would come again.
        boolean outage = ProviderOutage.of(new ModelCallFailure(ModelCallFailure.UPSTREAM_STATUS, status)) != null;
        return new Answer.Refused("STATUS_" + status, !outage);
    }

    private byte[] bytes(@Nullable Object result) {
        if (result instanceof byte[] raw) return raw;
        if (result instanceof String text) return text.getBytes(StandardCharsets.UTF_8);
        return mapper.writeValueAsBytes(result);
    }

    /** The arguments of the model's call of {@code tool}, as a JSON object's text; null when it made none. */
    static @Nullable String arguments(LlmApiProtocol protocol, JsonNode answer, String tool) {
        return switch (protocol) {
            case ANTHROPIC_MESSAGES -> {
                for (JsonNode part : answer.path("content"))
                    if ("tool_use".equals(part.path("type").asString(""))
                            && tool.equals(part.path("name").asString(""))
                            && part.path("input").isObject())
                        yield part.path("input").toString();
                yield null;
            }
            case OPENAI_RESPONSES -> {
                for (JsonNode part : answer.path("output"))
                    if ("function_call".equals(part.path("type").asString(""))
                            && tool.equals(part.path("name").asString(""))) yield text(part.path("arguments"));
                yield null;
            }
            case OPENAI_COMPLETIONS -> {
                for (JsonNode call :
                        answer.path("choices").path(0).path("message").path("tool_calls"))
                    if (tool.equals(call.path("function").path("name").asString("")))
                        yield text(call.path("function").path("arguments"));
                yield null;
            }
        };
    }

    private static @Nullable String text(JsonNode arguments) {
        return arguments.isString() ? arguments.asString() : null;
    }

    /**
     * One request: the system and input text, the one tool, a forced choice of it where the model supports one, and
     * the model's reasoning effort where it has one. The effort goes on the OpenAI protocols only, as a composition's
     * does. The proxy sets the upstream model and caps the output at the route's limit.
     */
    ObjectNode body(LlmApiProtocol protocol, Prompt prompt, boolean forced, @Nullable ReasoningEffort reasoningEffort) {
        var body = mapper.createObjectNode().put("model", "mentor");
        @Nullable
        String effort = reasoningEffort == null ? null : reasoningEffort.name().toLowerCase(Locale.ROOT);
        JsonNode parameters = mapper.readTree(prompt.toolParameters());
        var tool =
                mapper.createObjectNode().put("name", prompt.toolName()).put("description", prompt.toolDescription());
        switch (protocol) {
            case ANTHROPIC_MESSAGES -> {
                body.put("system", prompt.system());
                body.putArray("messages").addObject().put("role", "user").put("content", prompt.input());
                tool.set("input_schema", parameters);
                body.putArray("tools").add(tool);
                var choice = body.putObject("tool_choice").put("type", forced ? "tool" : "auto");
                if (forced) choice.put("name", prompt.toolName());
            }
            case OPENAI_RESPONSES -> {
                body.put("store", false).put("instructions", prompt.system()).put("input", prompt.input());
                tool.put("type", "function").set("parameters", parameters);
                body.putArray("tools").add(tool);
                if (forced)
                    body.putObject("tool_choice").put("type", "function").put("name", prompt.toolName());
                else body.put("tool_choice", "auto");
                if (effort != null) body.putObject("reasoning").put("effort", effort);
            }
            case OPENAI_COMPLETIONS -> {
                body.put("store", false);
                var messages = body.putArray("messages");
                messages.addObject().put("role", "system").put("content", prompt.system());
                messages.addObject().put("role", "user").put("content", prompt.input());
                tool.set("parameters", parameters);
                body.putArray("tools")
                        .add(mapper.createObjectNode().put("type", "function").set("function", tool));
                if (forced)
                    body.putObject("tool_choice")
                            .put("type", "function")
                            .putObject("function")
                            .put("name", prompt.toolName());
                else body.put("tool_choice", "auto");
                if (effort != null) body.put("reasoning_effort", effort);
            }
        }
        return body;
    }
}
