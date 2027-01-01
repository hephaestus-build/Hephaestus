package de.tum.cit.aet.hephaestus.ai.providers.probe;

import de.tum.cit.aet.hephaestus.ai.models.LlmApiProtocol;
import java.io.Serial;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Limits the output tokens of a model capability probe before the server reserves its cost. */
final class OutputLimit {
    private OutputLimit() {}

    /** A request names an output limit in its protocol's field that is not a positive whole number. */
    static final class Refused extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        Refused(String message) {
            super(message);
        }
    }

    /**
     * Sets each output-limit field of the protocol that the request names to at most {@code limit}, or writes {@code
     * limit} into the protocol's default field when the request names none. A JSON {@code null} counts as absent.
     *
     * @return the effective limit: the largest value that the request now names
     * @throws Refused when a field of the protocol is not a positive whole number
     */
    static long clamp(ObjectNode request, LlmApiProtocol protocol, long limit) {
        List<String> fields = fields(protocol);
        long effective = 0;
        for (String field : fields) {
            JsonNode value = request.get(field);
            if (value == null || value.isNull()) continue;
            if (!value.isIntegralNumber() || value.bigIntegerValue().signum() <= 0)
                throw new Refused("The output limit " + field + " of a model call must be a positive whole number");
            long clamped = value.canConvertToLong() ? Math.min(value.asLong(), limit) : limit;
            request.put(field, clamped);
            effective = Math.max(effective, clamped);
        }
        if (effective > 0) return effective;
        request.put(fields.getFirst(), limit);
        return limit;
    }

    /**
     * The fields that name an output limit on each chat wire; the first is the one written when the request names none.
     * On chat completions, {@code max_tokens} is the field that OpenAI-compatible servers (vLLM, Ollama, LiteLLM) accept
     * most widely; {@code max_completion_tokens} counts when the caller sends it.
     */
    private static List<String> fields(LlmApiProtocol protocol) {
        return switch (protocol) {
            case ANTHROPIC_MESSAGES -> List.of("max_tokens");
            case OPENAI_COMPLETIONS -> List.of("max_tokens", "max_completion_tokens");
            case OPENAI_RESPONSES -> List.of("max_output_tokens");
        };
    }
}
