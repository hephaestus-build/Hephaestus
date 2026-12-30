package de.tum.cit.aet.hephaestus.reviews.runtime;

import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.fields;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.object;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.text;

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
            require(owner.startsWith("run:"), "denied");
            String generation = header(request, "Generation");
            var binding = new RuntimeBinding(
                    Long.parseLong(workspace),
                    UUID.fromString(owner.substring(4)),
                    header(request, "Principal"),
                    Long.parseLong(generation),
                    header(request, "Audience"));
            require(
                    binding.workspace() > 0
                            && binding.generation() > 0
                            && workspace.equals(Long.toString(binding.workspace()))
                            && generation.equals(Long.toString(binding.generation()))
                            && owner.equals(binding.owner()),
                    "denied");
            var body = envelope.path("body");
            if (op.equals("close") || op.equals("record")) {
                require(binding.run().toString().equals(text(body, "run")), "denied");
            } else {
                var declared = body.path("owner");
                fields(declared, "kind id");
                require(
                        "run".equals(text(declared, "kind"))
                                && binding.run().toString().equals(text(declared, "id")),
                        "denied");
            }
            return object().put("ok", true).set("value", operations.invoke(binding, op, body));
        } catch (SecurityException denied) {
            return object().put("ok", false).put("reason", "denied");
        } catch (IllegalArgumentException | DateTimeParseException | JacksonException invalid) {
            String message = invalid.getMessage();
            return object().put("ok", false)
                    .put("reason", message != null && REFUSALS.contains(message) ? message : "invalid");
        }
    }

    private static String header(HttpServletRequest request, String name) {
        var values = Collections.list(request.getHeaders("X-Runtime-" + name));
        require(values.size() == 1, "denied");
        return values.getFirst();
    }
}
