package de.tum.cit.aet.hephaestus.aimodels.agent.catalog;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.aimodels.agent.proxy.LlmModelProbeGateway;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Uses synthetic text only. Network calls run outside the catalog's database transactions. */
@Service
public class LlmModelCapabilityProbe {
    private final ObjectProvider<LlmModelProbeGateway> gateways;
    private final ObjectMapper mapper;

    LlmModelCapabilityProbe(ObjectProvider<LlmModelProbeGateway> gateways, ObjectMapper mapper) {
        this.gateways = gateways;
        this.mapper = mapper;
    }

    /**
     * Tests whether the model makes a required tool call. Only a finished test returns a result: the call made, or a
     * required tool that the model rejects while it accepts the same call with automatic choice. Every other outcome
     * names its error class and establishes nothing.
     */
    public LlmModelCapabilitiesDTO probe(LlmModelResolver.ConnectionRef modelRef, LlmProbeTarget target, String model) {
        LlmModelProbeGateway gateway = gateways.getIfAvailable();
        if (gateway == null) return LlmModelCapabilitiesDTO.notFinished(ToolChoiceTestError.PROBE_UNAVAILABLE);
        UUID probeId = UUID.randomUUID();
        try {
            // A bad key, wrong endpoint or failed model is not evidence that forced choice is unsupported.
            var baseline =
                    gateway.call(probeId, modelRef, target.apiProtocol(), body(target.apiProtocol(), model, false));
            if (!served(baseline)) return LlmModelCapabilitiesDTO.notFinished(failure(baseline));
            var forced = gateway.call(probeId, modelRef, target.apiProtocol(), body(target.apiProtocol(), model, true));
            if (forced.refusal() == null && (forced.status() == 400 || forced.status() == 422))
                return LlmModelCapabilitiesDTO.finished(false);
            if (!served(forced)) return LlmModelCapabilitiesDTO.notFinished(failure(forced));
            JsonNode response = mapper.readTree(forced.body());
            boolean called = switch (target.apiProtocol()) {
                case ANTHROPIC_MESSAGES -> hasCall(response.path("content"), "tool_use");
                case OPENAI_RESPONSES -> hasCall(response.path("output"), "function_call");
                case OPENAI_COMPLETIONS -> {
                    boolean found = false;
                    for (JsonNode call :
                            response.path("choices").path(0).path("message").path("tool_calls"))
                        found |= "probe"
                                .equals(call.path("function").path("name").asString(""));
                    yield found;
                }
                default -> false;
            };
            // An answer without the call may be a model that ignores the choice once, so it establishes nothing.
            return called
                    ? LlmModelCapabilitiesDTO.finished(true)
                    : LlmModelCapabilitiesDTO.notFinished(ToolChoiceTestError.NO_CALL);
        } catch (Exception unavailable) {
            return LlmModelCapabilitiesDTO.notFinished(
                    timedOut(unavailable) ? ToolChoiceTestError.TIMEOUT : ToolChoiceTestError.PROBE_UNAVAILABLE);
        }
    }

    /**
     * Why a test of the model must not be sent now, or null when it may: the AI-choice and budget rules that the model
     * proxy applies to the test's calls, by the rule's name. Without an agent runtime no test can be sent.
     */
    public @Nullable String refusal(LlmModelResolver.ConnectionRef modelRef) {
        LlmModelProbeGateway gateway = gateways.getIfAvailable();
        return gateway == null ? "AGENT_RUNTIME_OFF" : gateway.refusal(modelRef);
    }

    private static boolean served(LlmModelProbeGateway.Answer answer) {
        return answer.refusal() == null && answer.status() >= 200 && answer.status() < 300;
    }

    private static ToolChoiceTestError failure(LlmModelProbeGateway.Answer answer) {
        String refusal = answer.refusal();
        if (refusal != null) return refusalError(refusal);
        return switch (answer.status()) {
            case 401, 403 -> ToolChoiceTestError.AUTH;
            case 408, 504 -> ToolChoiceTestError.TIMEOUT;
            default -> ToolChoiceTestError.PROVIDER_ERROR;
        };
    }

    private static ToolChoiceTestError refusalError(String refusal) {
        return LlmModelProbeGateway.isBudgetRefusal(refusal)
                ? ToolChoiceTestError.BUDGET
                : ToolChoiceTestError.PROBE_UNAVAILABLE;
    }

    private static boolean timedOut(Throwable failure) {
        for (@Nullable Throwable cause = failure; cause != null; cause = cause.getCause())
            if (cause instanceof TimeoutException) return true;
        return false;
    }

    private static boolean hasCall(JsonNode calls, String type) {
        for (JsonNode call : calls)
            if (type.equals(call.path("type").asString(""))
                    && "probe".equals(call.path("name").asString(""))) return true;
        return false;
    }

    private ObjectNode body(LlmApiProtocol protocol, String model, boolean forced) {
        var body = mapper.createObjectNode().put("model", model);
        var schema = mapper.createObjectNode().put("type", "object");
        schema.putObject("properties");
        schema.putArray("required");
        schema.put("additionalProperties", false);
        var tool = mapper.createObjectNode().put("name", "probe").put("description", "Confirm the connection.");
        if (protocol == LlmApiProtocol.ANTHROPIC_MESSAGES) {
            body.put("max_tokens", LlmModelProbeGateway.MAX_OUTPUT_TOKENS);
            body.putArray("messages").addObject().put("role", "user").put("content", "Call probe.");
            tool.set("input_schema", schema);
            body.putArray("tools").add(tool);
            var choice = body.putObject("tool_choice").put("type", forced ? "tool" : "auto");
            if (forced) choice.put("name", "probe");
        } else if (protocol == LlmApiProtocol.OPENAI_RESPONSES) {
            body.put("max_output_tokens", LlmModelProbeGateway.MAX_OUTPUT_TOKENS)
                    .put("store", false)
                    .put("input", "Call probe.");
            tool.put("type", "function").set("parameters", schema);
            body.putArray("tools").add(tool);
            if (forced) body.putObject("tool_choice").put("type", "function").put("name", "probe");
            else body.put("tool_choice", "auto");
        } else {
            body.put("max_completion_tokens", LlmModelProbeGateway.MAX_OUTPUT_TOKENS)
                    .put("store", false);
            body.putArray("messages").addObject().put("role", "user").put("content", "Call probe.");
            tool.set("parameters", schema);
            body.putArray("tools")
                    .add(mapper.createObjectNode().put("type", "function").set("function", tool));
            if (forced)
                body.putObject("tool_choice")
                        .put("type", "function")
                        .putObject("function")
                        .put("name", "probe");
            else body.put("tool_choice", "auto");
        }
        return body;
    }
}
