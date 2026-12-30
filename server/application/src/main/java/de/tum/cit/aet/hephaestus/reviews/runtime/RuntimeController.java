package de.tum.cit.aet.hephaestus.reviews.runtime;

import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.fields;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.object;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.aimodels.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Hidden
@RestController
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class RuntimeController {
    private static final int LIMIT = 4 * 1024 * 1024;
    private static final Set<String> REFUSALS = Set.of(
            "denied",
            "stale",
            "conflict",
            "invalid",
            "gone",
            "unsupported",
            "budget",
            "wrongAudience",
            "trial",
            "unknown",
            "unbound",
            "outOfOrder");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final ReviewOperations operations;
    private final SessionOperations sessions;
    private final TextOperations texts;

    @PostMapping(value = "/internal/runtime/{op}", consumes = MediaType.APPLICATION_JSON_VALUE)
    JsonNode invoke(@PathVariable String op, HttpServletRequest request) throws IOException {
        try {
            var bytes = request.getInputStream().readNBytes(LIMIT + 1);
            require(bytes.length > 0 && bytes.length <= LIMIT, "invalid");
            var envelope = JSON.readTree(bytes);
            fields(envelope, "op key workspace body");
            require(op.equals(text(envelope, "op")), "invalid");
            text(envelope, "key");
            String workspace = header(request, "Workspace");
            require(text(envelope, "workspace").equals(workspace), "denied");
            String owner = header(request, "Owner");
            String generation = header(request, "Generation");
            String principal = header(request, "Principal");
            String audience = header(request, "Audience");
            if (workspace.equals(RuntimeClient.INSTANCE)) {
                require(
                        owner.startsWith("run:")
                                && principal.equals("system")
                                && audience.equals("OPERATIONAL")
                                && generation.equals("1"),
                        "denied");
                String run = owner.substring(4);
                sameRun(op, envelope.path("body"), run);
                return object().put("ok", true).set("value", texts.invoke(run, op, envelope.path("body")));
            }
            long ws = Long.parseLong(workspace);
            long epoch = Long.parseLong(generation);
            require(
                    ws > 0
                            && epoch > 0
                            && workspace.equals(Long.toString(ws))
                            && generation.equals(Long.toString(epoch)),
                    "denied");
            var body = envelope.path("body");
            if (!owner.startsWith("run:")) {
                require(
                        principal.matches("account:[1-9][0-9]*")
                                && Set.of("PERSONAL", "BOARD", "OPERATIONAL").contains(audience),
                        "denied");
                UUID review = null;
                UUID result = null;
                if (audience.equals("BOARD")) {
                    var value = header(request, "Review");
                    review = UUID.fromString(value);
                    require(value.equals(review.toString()), "denied");
                    String source = header(request, "Result");
                    result = UUID.fromString(source);
                    require(source.equals(result.toString()), "denied");
                } else {
                    require(
                            request.getHeader("X-Runtime-Review") == null
                                    && request.getHeader("X-Runtime-Result") == null,
                            "denied");
                }
                var session =
                        new Binding(ws, owner, Long.parseLong(principal.substring(8)), epoch, audience, review, result);
                return object().put("ok", true).set("value", sessions.invoke(session, op, body));
            }
            var binding = new RuntimeBinding(ws, UUID.fromString(owner.substring(4)), principal, epoch, audience);
            require(owner.equals(binding.owner()), "denied");
            sameRun(op, body, binding.run().toString());
            return object().put("ok", true).set("value", operations.invoke(binding, op, body));
        } catch (SecurityException denied) {
            return object().put("ok", false).put("reason", "denied");
        } catch (IllegalArgumentException | DateTimeParseException | JacksonException invalid) {
            String message = invalid.getMessage();
            return object().put("ok", false)
                    .put("reason", message != null && REFUSALS.contains(message) ? message : "invalid");
        }
    }

    private static void sameRun(String op, JsonNode body, String run) {
        if (op.equals("close") || op.equals("record")) {
            require(run.equals(text(body, "run")), "denied");
            return;
        }
        var declared = body.path("owner");
        fields(declared, "kind id");
        require("run".equals(text(declared, "kind")) && run.equals(text(declared, "id")), "denied");
    }

    private static String header(HttpServletRequest request, String name) {
        var values = Collections.list(request.getHeaders("X-Runtime-" + name));
        require(values.size() == 1, "denied");
        return values.getFirst();
    }
}
