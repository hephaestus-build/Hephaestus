package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.fields;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.object;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.text;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.ai.budgets.runtime.ModelPermission;
import de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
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
@Slf4j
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
            "paused",
            "workspacePaused",
            "wrongAudience",
            "trial",
            "unknown",
            "unbound",
            "later",
            "tooLarge",
            "outOfOrder");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final ReviewOperations operations;
    private final SessionOperations sessions;
    private final RuntimeOrganizations organizations;

    /** What {@link #dispatch} answers. Its text hides the key of the provider, also from the logs of Spring. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Dispatched(
            boolean ok,
            @Nullable ModelPermission value,
            @Nullable String reason) {}

    @PostMapping(value = "/internal/runtime/dispatch", consumes = MediaType.APPLICATION_JSON_VALUE)
    Dispatched dispatch(HttpServletRequest request) throws IOException {
        return answer(
                "dispatch",
                request,
                sessions::dispatch,
                operations::dispatch,
                permission -> new Dispatched(true, permission, null),
                reason -> new Dispatched(false, null, reason));
    }

    @PostMapping(value = "/internal/runtime/{op}", consumes = MediaType.APPLICATION_JSON_VALUE)
    JsonNode invoke(@PathVariable String op, HttpServletRequest request) throws IOException {
        return answer(
                op,
                request,
                (binding, body) -> sessions.invoke(binding, op, body),
                (binding, body) -> operations.invoke(binding, op, body),
                value -> object().put("ok", true).set("value", value),
                reason -> object().put("ok", false).put("reason", reason));
    }

    private <T, R> R answer(
            String op,
            HttpServletRequest request,
            BiFunction<Binding, JsonNode, T> ofSession,
            BiFunction<RuntimeBinding, JsonNode, T> ofRun,
            Function<T, R> accepted,
            Function<String, R> refused)
            throws IOException {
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
                boolean person = principal.matches("account:[1-9][0-9]{0,18}");
                require(
                        (person || principal.equals("system"))
                                && Set.of("PERSONAL", "OPERATIONAL").contains(audience),
                        "denied");
                long account = person ? Long.parseLong(principal.substring(8)) : 0;
                var session = new Binding(ws, owner, account, epoch, audience);
                return accepted.apply(organizations.inWorkspace(ws, () -> ofSession.apply(session, body)));
            }
            var binding = new RuntimeBinding(ws, UUID.fromString(owner.substring(4)), principal, epoch, audience);
            require(owner.equals(binding.owner()), "denied");
            sameRun(op, body, binding.run().toString());
            return accepted.apply(organizations.inWorkspace(ws, () -> ofRun.apply(binding, body)));
        } catch (SecurityException denied) {
            return refused.apply(traced(op, "denied", denied));
        } catch (IllegalArgumentException | DateTimeParseException | JacksonException invalid) {
            String message = invalid.getMessage();
            return refused.apply(
                    traced(op, message != null && REFUSALS.contains(message) ? message : "invalid", invalid));
        }
    }

    /** The engine takes a refusal as an answer, so this line is its only trace here. */
    private static String traced(String op, String reason, RuntimeException cause) {
        log.atInfo()
                .addKeyValue("event.name", "runtime.call.refused")
                .addKeyValue("runtime.operation", op)
                .addKeyValue("runtime.refusal", reason)
                .addKeyValue("runtime.rule", rule(cause))
                .log("Refused a call of the engine");
        return reason;
    }

    /** The place in this package that refused. The message of a parser can quote the call, so it is not in the log. */
    private static String rule(RuntimeException cause) {
        for (var frame : cause.getStackTrace()) {
            String type = frame.getClassName();
            if (type.startsWith(RuntimeController.class.getPackageName() + ".")
                    && !frame.getMethodName().equals("require"))
                return type.substring(type.lastIndexOf('.') + 1) + "." + frame.getMethodName() + ":"
                        + frame.getLineNumber();
        }
        return "unknown";
    }

    private static void sameRun(String op, JsonNode body, String run) {
        if (op.equals("close") || op.equals("record") || op.equals("result")) {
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
