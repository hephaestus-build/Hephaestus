package de.tum.cit.aet.hephaestus.ai.budgets.probe;

import java.io.Serial;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Limits the output tokens of a model capability probe before the server reserves its cost. */
final class OutputLimit {
    /**
     * The fields that name an output limit; the first is the one written when the request names none. {@code max_tokens}
     * is the field that OpenAI-compatible servers (vLLM, Ollama, LiteLLM) accept most widely; {@code
     * max_completion_tokens} counts when the caller sends it.
     */
    private static final List<String> FIELDS = List.of("max_tokens", "max_completion_tokens");

    private OutputLimit() {}

    /** A request names an output limit that is not a positive whole number. */
    static final class Refused extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        Refused(String message) {
            super(message);
        }
    }

    /**
     * Sets each output-limit field that the request names to at most {@code limit}, or writes {@code
     * limit} into {@code max_tokens} when the request names none. A JSON {@code null} counts as absent.
     *
     * @return the effective limit: the largest value that the request now names
     * @throws Refused when a field is not a positive whole number
     */
    static long clamp(ObjectNode request, long limit) {
        long effective = 0;
        for (String field : FIELDS) {
            JsonNode value = request.get(field);
            if (value == null || value.isNull()) continue;
            if (!value.isIntegralNumber() || value.bigIntegerValue().signum() <= 0)
                throw new Refused("The output limit " + field + " of a model call must be a positive whole number");
            long clamped = value.canConvertToLong() ? Math.min(value.asLong(), limit) : limit;
            request.put(field, clamped);
            effective = Math.max(effective, clamped);
        }
        if (effective > 0) return effective;
        request.put(FIELDS.getFirst(), limit);
        return limit;
    }
}
