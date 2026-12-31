package de.tum.cit.aet.hephaestus.reviews.runtime;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** A rejected answer belongs to the protected step. The event carries only its reason code. */
public record RunFailureDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        String reason,

        @Nullable String field,
        @Nullable String answer) {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static @Nullable RunFailureDTO from(String value) {
        try {
            var failure = JSON.readTree(value).path("failure");
            if (!failure.isObject()) return null;
            RuntimeProtocol.fields(failure, "reason field answer");
            var reason = RuntimeProtocol.text(failure, "reason");
            var field = failure.has("field") ? RuntimeProtocol.text(failure, "field") : null;
            var answer = failure.path("answer");
            if (failure.has("answer") && !answer.isString()) return null;
            return new RunFailureDTO(reason, field, answer.isString() ? answer.asString() : null);
        } catch (JacksonException | IllegalArgumentException ignored) {
            return null;
        }
    }
}
