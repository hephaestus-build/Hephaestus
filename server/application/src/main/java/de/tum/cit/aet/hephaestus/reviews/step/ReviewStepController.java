package de.tum.cit.aet.hephaestus.reviews.step;

import static de.tum.cit.aet.hephaestus.reviews.step.ReviewCallLimits.STANDARD;
import static de.tum.cit.aet.hephaestus.reviews.step.ReviewSteps.refused;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.ReadsContext;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.FailureReason;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.Model;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The journal of a running review. */
@SandboxRoute
@RestController
@RequestMapping("/internal/agent/runs/{runId}/review/calls")
@PreAuthorize("isAuthenticated()")
@ConditionalOnAgentRuntime
@ConditionalOnBooleanProperty(RuntimeRole.AGENT_ENABLED_PROPERTY)
@Profile("!specs & !cds-training")
@ApiResponse(
        responseCode = "422",
        description = "The call or its contents do not fit the review journal",
        content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "Problem")))
@RequiredArgsConstructor
public class ReviewStepController {
    private static final int REFUSED_BYTES = 512 * 1024;
    private static final int LOG_BYTES = 512 * 1024;

    private final ReviewSteps steps;
    private final JsonMapper json;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record BegunCall(UUID id, @Nullable ReviewSteps.Answer answer) {}

    @PostMapping
    @ReadsContext
    BegunCall begin(SandboxRun run, @RequestBody JsonNode request) {
        requireReview(run);
        if (!request.isObject()) throw refused("Give a call object.");
        String key = string(request, "key", 64);
        if (key == null || !key.matches("[0-9a-f]{64}")) throw refused("Give the call's SHA-256 key.");
        var kind = enumValue(ReviewStepKind.class, string(request, "kind", 8));
        if (kind == null) throw refused("Set the call kind to AGENT or WORKFLOW.");
        var model = switch (string(request, "model", 6)) {
            case null -> null;
            case "quick" -> Model.QUICK;
            case "strong" -> Model.STRONG;
            default -> throw refused("Set the model to quick or strong.");
        };
        var practice = string(request, "practice", 64);
        if ((kind == ReviewStepKind.AGENT) != (model != null) || (kind == ReviewStepKind.AGENT && practice == null))
            throw refused("An agent needs a practice and a model. A workflow uses no model.");
        var begun = steps.begin(
                run.fence(),
                new ReviewSteps.Begin(
                        key,
                        uuid(string(request, "parent", 36)),
                        kind,
                        string(request, "phase", 128),
                        string(request, "label", 512),
                        practice,
                        model));
        return new BegunCall(begun.id(), begun.answer());
    }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ReadsContext
    void end(SandboxRun run, @PathVariable UUID id, @RequestBody JsonNode request) {
        requireReview(run);
        if (!request.isObject() || request.has("answer") == request.has("failure"))
            throw refused("Give either an answer or a failure.");
        var content = json.createObjectNode();
        var reason = request.has("answer") ? null : failure(request.path("failure"), content);
        if (reason == null) content.set("answer", ReviewStepContent.masked(request.path("answer")));
        var refused = json.createArrayNode();
        if (request.has("refused")) {
            var values = request.path("refused");
            if (!values.isArray()) throw refused("Give refused answers as a list.");
            for (var entry : values) {
                var why = string(entry, "reason", 4096);
                if (!entry.has("answer") || why == null) throw refused("Each refusal needs an answer and a reason.");
                refused.addObject()
                        .put("reason", ReviewStepContent.masked(why))
                        .set("answer", ReviewStepContent.masked(entry.path("answer")));
            }
        }
        var searched = json.createArrayNode();
        if (request.has("searched")) {
            var values = request.path("searched");
            if (reason != null
                    || !values.isArray()
                    || values.size() > 64
                    || !values.valueStream()
                            .allMatch(value ->
                                    value.isString() && value.asString().matches("[a-z][a-z0-9._-]{0,127}")))
                throw refused("Give the source kinds searched by a successful call.");
            values.forEach(searched::add);
        }
        content.set("searched", searched);
        limit(refused, REFUSED_BYTES + 4096);
        content.set("refused", refused);
        limit(content, REFUSED_BYTES + STANDARD.answerBytes() + 16 * 1024);
        if (reason == null) limit(content.path("answer"), STANDARD.answerBytes());
        steps.end(run.fence(), id, new ReviewSteps.Finish(reason, content));
    }

    @PutMapping("/{id}/log")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ReadsContext
    void log(SandboxRun run, @PathVariable UUID id, @RequestBody JsonNode lines) {
        requireReview(run);
        if (!lines.isArray() || !lines.valueStream().allMatch(JsonNode::isString))
            throw refused("Give the log as a list of lines.");
        var masked = ReviewStepContent.masked(lines);
        limit(masked, LOG_BYTES);
        steps.log(run.fence(), id, masked);
    }

    private FailureReason failure(JsonNode failure, ObjectNode content) {
        var reason = enumValue(FailureReason.class, string(failure, "reason", 32));
        var message = string(failure, "message", 4096);
        if (reason == null || message == null) throw refused("A failure needs a known reason and a message.");
        var kept = content.putObject("failure")
                .put("reason", reason.name())
                .put("message", ReviewStepContent.masked(message));
        var at = string(failure, "at", 256);
        if (at == null) kept.putNull("at");
        else kept.put("at", ReviewStepContent.masked(at));
        return reason;
    }

    private void limit(JsonNode node, int limit) {
        if (ReviewStepContent.bytes(json.writeValueAsString(node)) > limit) throw refused(FailureReason.LIMIT.name());
    }

    private static @Nullable String string(JsonNode value, String field, int max) {
        if (!value.has(field)) return null;
        var node = value.path(field);
        if (!node.isString() || node.asString().length() > max) throw refused("Invalid " + field + ".");
        return node.asString();
    }

    private static @Nullable UUID uuid(@Nullable String value) {
        if (value == null) return null;
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException invalid) {
            throw refused("The parent is not a call id.");
        }
    }

    private static <E extends Enum<E>> @Nullable E enumValue(Class<E> type, @Nullable String value) {
        if (value == null) return null;
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException invalid) {
            throw refused("Invalid " + type.getSimpleName() + ".");
        }
    }

    private static void requireReview(SandboxRun run) {
        if (run.kind() != AgentRunKind.REVIEW) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
