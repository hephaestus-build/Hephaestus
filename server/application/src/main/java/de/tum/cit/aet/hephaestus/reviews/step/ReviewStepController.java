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
import de.tum.cit.aet.hephaestus.reviews.job.ReviewSandboxBinding;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.Effort;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.FailureReason;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.Model;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.BooleanNode;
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
    private static final int TRACE_BYTES = 128 * 1024;
    private static final int LOG_BYTES = 64 * 1024;

    private final ReviewSteps steps;
    private final JsonMapper json;
    private final ReviewSandboxBinding binding;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record BegunCall(UUID id, ReviewSteps.@Nullable Answer answer) {}

    @PostMapping
    @ApiResponse(
            responseCode = "200",
            description = "The call to run, or the answer that the review already has for it",
            useReturnTypeSchema = true)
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
        if ((kind == ReviewStepKind.AGENT) != (model != null))
            throw refused("An agent needs a model. A workflow uses no model.");
        var effort = switch (string(request, "effort", 6)) {
            case null -> null;
            case "low" -> Effort.LOW;
            case "medium" -> Effort.MEDIUM;
            case "high" -> Effort.HIGH;
            default -> throw refused("Set reasoning effort to low, medium, or high.");
        };
        if (model == null && effort != null) throw refused("Only an agent has reasoning effort.");
        UUID reader = reader(request);
        if (reader != null && kind != ReviewStepKind.AGENT) throw refused("Only an agent call can name a reader.");
        binding.require(run, reader != null);
        var call = new ReviewSteps.Begin(
                key,
                uuid(string(request, "parent", 36)),
                kind,
                string(request, "phase", 128),
                string(request, "label", 512),
                model,
                effort,
                asked(kind, request.path("asked")));
        var begun = reader == null ? steps.begin(run.fence(), call) : steps.begin(run.fence(), call, reader);
        return new BegunCall(begun.id(), begun.answer());
    }

    @PutMapping("/{id}/start")
    @ApiResponse(responseCode = "204", description = "The start is stored")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ReadsContext
    void start(SandboxRun run, @PathVariable UUID id) {
        requireReview(run);
        binding.require(run);
        steps.start(run.fence(), id);
    }

    @PutMapping("/{id}")
    @ApiResponse(
            responseCode = "200",
            description = "The end is stored. An agent gets its answer back as the journal keeps it",
            useReturnTypeSchema = true)
    @ApiResponse(responseCode = "204", description = "The end is stored", content = @Content)
    @ReadsContext
    ResponseEntity<ReviewSteps.Answer> end(SandboxRun run, @PathVariable UUID id, @RequestBody JsonNode request) {
        requireReview(run);
        binding.require(run);
        if (!request.isObject() || request.has("answer") == request.has("failure"))
            throw refused("Give either an answer or a failure.");
        var content = json.createObjectNode();
        var reason = request.has("answer") ? null : failure(request.path("failure"), content);
        if (reason == null) {
            var answer = ReviewStepContent.masked(request.path("answer"));
            limit(answer, STANDARD.answerBytes(), "Give a shorter answer. The limit is 128 KiB.");
            content.set("answer", answer);
        }
        var refused = json.createArrayNode();
        int total = 0;
        if (request.has("refused")) {
            var entries = list(request.path("refused"), "refused answers");
            total = entries.size();
            int remaining = TRACE_BYTES - 256;
            for (var entry : entries) {
                var why = string(entry, "reason", 4096);
                if (!entry.has("answer") || why == null) throw refused("Each refusal needs an answer and a reason.");
                long at = number(entry.path("at"), "the time of a refusal");
                var kept = json.createObjectNode().put("at", at);
                kept.put("reason", ReviewStepContent.masked(why));
                kept.set("answer", ReviewStepContent.masked(entry.path("answer")));
                remaining -= bytes(kept) + 1;
                if (remaining < 0) {
                    refused.addObject()
                            .put("at", at)
                            .putNull("answer")
                            .put("reason", "The remaining refused answers were omitted.");
                    break;
                }
                refused.add(kept);
            }
        }
        content.set("refused", refused);
        content.put("refusedAnswers", total);
        if (request.has("tokens")) content.put("tokens", number(request.path("tokens"), "used tokens"));
        if (request.has("did")) content.set("did", did(request.path("did")));
        if (request.has("facts")) {
            var facts = ReviewStepContent.masked(request.path("facts"));
            if (facts.path("read")
                    .valueStream()
                    .anyMatch(source -> source.path("missed").size() > 200))
                throw refused("List at most 200 missed names for each source.");
            if (facts.isObject()) content.set("facts", facts);
        }
        var answer = steps.end(run.fence(), id, new ReviewSteps.Finish(reason, content));
        return answer == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(answer);
    }

    @PutMapping("/{id}/log")
    @ApiResponse(responseCode = "204", description = "The log is stored")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ReadsContext
    void log(SandboxRun run, @PathVariable UUID id, @RequestBody JsonNode lines) {
        requireReview(run);
        binding.require(run);
        var kept = json.createArrayNode();
        for (var line : list(lines, "log")) {
            var at = line.path("at");
            number(at, "the time of a log line");
            var keptLine = kept.addObject().put("text", ReviewStepContent.masked(required(line, "text")));
            keptLine.set("at", at);
        }
        limit(kept, LOG_BYTES, "Keep the workflow log within 64 KiB.");
        steps.log(run.fence(), id, kept);
    }

    private JsonNode asked(ReviewStepKind kind, JsonNode asked) {
        if (kind == ReviewStepKind.WORKFLOW) {
            var kept = json.createObjectNode().put("workflow", ReviewStepContent.masked(required(asked, "workflow")));
            kept.set("practices", words(asked.path("practices"), "practice keys"));
            kept.set("people", words(asked.path("people"), "people ids"));
            if (asked.has("args")) kept.set("args", ReviewStepContent.masked(asked.path("args")));
            return kept;
        }
        var prompt = required(asked, "prompt");
        var kept = json.createObjectNode().put("prompt", ReviewStepContent.masked(prompt));
        if (asked.has("data")) kept.set("data", ReviewStepContent.masked(asked.path("data")));
        var parts = kept.putArray("parts");
        for (var part : list(asked.path("parts"), "parts")) {
            var one = parts.addObject()
                    .put("title", ReviewStepContent.masked(required(part, "title")))
                    .put("characters", number(part.path("characters"), "part characters"));
            one.set("paths", words(part.path("paths"), "part paths"));
            one.set("sources", words(part.path("sources"), "part sources"));
        }
        if (bytes(kept) <= TRACE_BYTES) return kept;
        // Keep the dependency on the work answer even when the remaining trace fields are too large.
        if (BooleanNode.TRUE.equals(kept.path("data").path("onWork")))
            kept.putObject("data").put("onWork", true);
        else kept.remove("data");
        kept.putArray("parts");
        kept.put("truncated", true);
        String masked = ReviewStepContent.masked(prompt);
        int start = 0;
        int end = masked.codePointCount(0, masked.length());
        while (start < end) {
            int middle = (start + end + 1) / 2;
            if (bytes(kept.put("prompt", masked.substring(0, masked.offsetByCodePoints(0, middle)))) <= TRACE_BYTES)
                start = middle;
            else end = middle - 1;
        }
        return kept.put("prompt", masked.substring(0, masked.offsetByCodePoints(0, start)));
    }

    private ArrayNode did(JsonNode entries) {
        var kept = json.createArrayNode();
        int remaining = TRACE_BYTES - 256;
        for (var entry : list(entries, "tool calls")) {
            long at = number(entry.path("at"), "the time of a tool call");
            var tool = json.createObjectNode()
                    .put("at", at)
                    .put("tool", ReviewStepContent.masked(required(entry, "tool")))
                    .put("on", ReviewStepContent.masked(required(entry, "on")));
            if (entry.has("failed")) {
                if (!entry.path("failed").isBoolean() || !entry.path("failed").asBoolean())
                    throw refused("Set failed to true for a failed tool call.");
                tool.put("failed", true);
            }
            remaining -= bytes(tool) + 1;
            if (remaining < 0) {
                kept.addObject()
                        .put("at", at)
                        .put("tool", "journal")
                        .put("on", "The remaining tool calls were omitted.");
                break;
            }
            kept.add(tool);
        }
        return kept;
    }

    private ArrayNode words(JsonNode values, String field) {
        var kept = json.createArrayNode();
        for (var value : list(values, field)) {
            if (!value.isString()) throw refused("Give " + field + " as a list of strings.");
            kept.add(ReviewStepContent.masked(value.asString()));
        }
        limit(kept, TRACE_BYTES, "Keep " + field + " within 128 KiB.");
        return kept;
    }

    private static JsonNode list(JsonNode values, String name) {
        if (!values.isArray()) throw refused("Give " + name + " as a list.");
        return values;
    }

    private static String required(JsonNode value, String field) {
        var node = value.path(field);
        if (!node.isString()) throw refused("Give " + field + " as text.");
        return node.asString();
    }

    private static long number(JsonNode node, String field) {
        if (!node.isIntegralNumber()
                || !node.canConvertToLong()
                || node.asLong() < 0
                || node.asLong() > 9_007_199_254_740_991L)
            throw refused("Give " + field + " as a nonnegative integer.");
        return node.asLong();
    }

    private FailureReason failure(JsonNode failure, ObjectNode content) {
        var reason = enumValue(FailureReason.class, string(failure, "reason", 32));
        var message = string(failure, "message", 4096);
        if (reason == null
                || message == null
                || reason == FailureReason.PROVIDER_AWAY
                || reason == FailureReason.INTERRUPTED) throw refused("A failure needs a known reason and a message.");
        var kept = content.putObject("failure")
                .put("reason", reason.name())
                .put("message", ReviewStepContent.masked(message));
        var at = string(failure, "at", 256);
        if (at == null) kept.putNull("at");
        else kept.put("at", ReviewStepContent.masked(at));
        return reason;
    }

    private void limit(JsonNode node, int limit, String message) {
        if (bytes(node) > limit) throw refused(message);
    }

    private int bytes(JsonNode node) {
        return ReviewStepContent.bytes(json.writeValueAsString(node));
    }

    private static @Nullable String string(JsonNode value, String field, int max) {
        if (!value.hasNonNull(field)) return null;
        var node = value.path(field);
        if (!node.isString() || node.asString().length() > max) throw refused("Invalid " + field + ".");
        return node.asString();
    }

    private static @Nullable UUID reader(JsonNode request) {
        var value = string(request, "reader", 36);
        if (value == null) return null;
        try {
            var id = UUID.fromString(value);
            if (id.toString().equals(value)) return id;
        } catch (IllegalArgumentException invalid) {
            throw new JobDeliveryException("Give reader as an entry id.", invalid);
        }
        throw refused("Give reader as an entry id.");
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // UUID parsing can quote the submitted parent id.
    private static @Nullable UUID uuid(@Nullable String value) {
        if (value == null) return null;
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException invalid) {
            throw refused("The parent is not a call id.");
        }
    }

    @SuppressWarnings("PMD.PreserveStackTrace") // The cause can quote the submitted field value.
    private static <E extends Enum<E>> @Nullable E enumValue(Class<E> type, @Nullable String value) {
        if (value == null) return null;
        try {
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            throw refused("Invalid " + type.getSimpleName() + ".");
        }
    }

    private static void requireReview(SandboxRun run) {
        if (run.kind() != AgentRunKind.REVIEW) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
