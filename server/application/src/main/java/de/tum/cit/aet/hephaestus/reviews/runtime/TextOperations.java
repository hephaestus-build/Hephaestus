package de.tum.cit.aet.hephaestus.reviews.runtime;

import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.fields;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.object;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.positive;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.aimodels.runtime.TextCallbacks;
import de.tum.cit.aet.hephaestus.aimodels.runtime.WorkspaceTexts;
import de.tum.cit.aet.hephaestus.platform.persistence.StorableText;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** The operations of a text run: one model call, then one record. A text run has no source and no result. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class TextOperations {
    private final TextCallbacks installation;
    private final WorkspaceTexts workspaces;

    /** A run of the installation. */
    JsonNode invoke(String run, String op, JsonNode body) {
        return invoke(installation, run, op, body);
    }

    JsonNode invoke(long workspace, String run, String op, JsonNode body) {
        return invoke(workspaces.of(workspace), run, op, body);
    }

    private static JsonNode invoke(TextCallbacks runs, String run, String op, JsonNode body) {
        return switch (op) {
            case "reserve" -> {
                fields(body, "owner call attempt inputDigest role maxInput");
                require("text".equals(text(body, "role")), "denied");
                yield runs.reserve(call(run, body), "text", positive(body, "maxInput"));
            }
            case "dispatch" -> {
                fields(body, "owner call attempt inputDigest lease");
                yield runs.dispatch(call(run, body), text(body, "lease"));
            }
            case "settle" -> {
                RuntimeProtocol.settlement(body);
                yield runs.settle(call(run, body), body, RuntimeProtocol.digest(body));
            }
            case "record" -> {
                end(runs, run, body);
                yield object().put("position", 1);
            }
            default -> throw new IllegalArgumentException("unsupported");
        };
    }

    private static void end(TextCallbacks runs, String run, JsonNode body) {
        require("text".equals(text(body, "kind")) && positive(body, "position") == 1, "invalid");
        String asked = text(body, "asked");
        require(asked.matches("[0-9a-f]{64}"), "invalid");
        switch (text(body, "state")) {
            case "finished" -> {
                fields(body, "run position kind asked state text");
                var answer = body.path("text");
                require(answer.isString(), "invalid");
                String value = answer.asString();
                if (value.isBlank() || !StorableText.isStorable(value)) runs.ended(run, asked, null, "INVALID_ANSWER");
                else runs.ended(run, asked, value, null);
            }
            case "failed" -> {
                fields(body, "run position kind asked state reason");
                runs.ended(run, asked, null, RuntimeProtocol.gap("failed", text(body, "reason")));
            }
            default -> throw new IllegalArgumentException("invalid");
        }
    }

    private static TextCallbacks.Call call(String run, JsonNode body) {
        String call = text(body, "call");
        String input = text(body, "inputDigest");
        require(call.matches("[0-9a-f]{64}") && input.matches("[0-9a-f]{64}"), "invalid");
        return new TextCallbacks.Call(run, call, positive(body, "attempt"), input);
    }
}
