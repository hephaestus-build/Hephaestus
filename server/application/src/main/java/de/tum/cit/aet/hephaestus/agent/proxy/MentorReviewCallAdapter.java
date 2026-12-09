package de.tum.cit.aet.hephaestus.agent.proxy;

import de.tum.cit.aet.hephaestus.agent.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agent.catalog.ReasoningEffort;
import de.tum.cit.aet.hephaestus.agent.config.MentorReviewRouteAdapter;
import de.tum.cit.aet.hephaestus.agent.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.observability.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.practices.spi.ModelKind;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Calls the model for a sealed review's mentor attempt, in process and without a stream, on the attempt's frozen route
 * as it routes now ({@link MentorReviewRouteAdapter#current}). The call takes every rule of a sandbox's call: the AI choice,
 * the budget, the pool, the ledger row billed to the attempt ({@link UsageSourceType#MENTOR_ATTEMPT}), and the
 * attempt's dispatch fence around the send ({@link ProxyRoutingService#sendMentorRequest}).
 */
@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class MentorReviewCallAdapter implements ReviewModelCalls {
    private static final int MAX_RESPONSE_BYTES = 1024 * 1024;

    private final LlmProxyService proxy;
    private final MentorReviewRouteAdapter routes;
    private final ObjectMapper mapper;

    @Override
    public Answer ask(Call call) {
        var routed = routes.current(call.scope(), call.review(), call.route()).orElse(null);
        if (routed == null) return new Answer.Refused("ROUTE_CHANGED", true);
        var protocol = LlmApiProtocol.parse(routed.model().apiProtocol())
                .filter(parsed -> parsed.serves(ModelKind.CHAT))
                .orElse(null);
        if (protocol == null) return new Answer.Refused("PROTOCOL_UNSUPPORTED", true);
        long workspace = call.review().workspaceId();
        var routing = new ProxyRouting(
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
                        routed.model().contextWindow(), routed.model().maxOutputTokens()));
        var body = body(
                protocol,
                call.prompt(),
                routed.model().forcedToolChoice(),
                routed.model().reasoningEffort());
        var previous = MDC.getCopyOfContextMap();
        try {
            // The pass may run on a thread that served another owner's work: this call names only its own.
            MDC.remove(StructuredLogKeys.RUN_ID);
            MDC.remove(StructuredLogKeys.RUN_EPOCH);
            MDC.remove(StructuredLogKeys.JOB_ID);
            MDC.remove(StructuredLogKeys.JOB_ATTEMPT);
            MDC.put(StructuredLogKeys.WORKSPACE_ID, Long.toString(workspace));
            MDC.put(StructuredLogKeys.REVIEW_ID, call.review().reviewId().toString());
            var response = Objects.requireNonNull(
                    proxy.serve(routing, protocol, null, new HttpHeaders(), mapper.writeValueAsBytes(body), null));
            int status = response.getStatusCode().value();
            if (status < 200 || status >= 300) {
                @Nullable String refused = response.getHeaders().getFirst(LlmProxyService.REFUSAL_HEADER);
                boolean ended = status == HttpStatus.CONFLICT.value() || status == HttpStatus.FORBIDDEN.value();
                return new Answer.Refused(refused == null ? "STATUS_" + status : refused, ended);
            }
            byte[] bytes = bytes(response.getBody());
            if (bytes.length > MAX_RESPONSE_BYTES) return new Answer.Refused("RESPONSE_TOO_LARGE", false);
            @Nullable
            String arguments =
                    arguments(protocol, mapper.readTree(bytes), call.prompt().toolName());
            return arguments == null
                    ? new Answer.NoCall()
                    : new Answer.Called(arguments, routed.model().upstreamModelId());
        } finally {
            if (previous == null) MDC.clear();
            else MDC.setContextMap(previous);
        }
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
     * does: the Messages API's thinking takes a token budget instead, and refuses a forced tool choice. The proxy sets
     * the upstream model and caps the output at the route's limit.
     */
    ObjectNode body(
            LlmApiProtocol protocol,
            WorkPlaceCompositions.Prompt prompt,
            boolean forced,
            @Nullable ReasoningEffort reasoningEffort) {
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
