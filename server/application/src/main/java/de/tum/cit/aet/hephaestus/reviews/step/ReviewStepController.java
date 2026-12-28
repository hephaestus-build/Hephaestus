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
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerifier;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.Effort;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.FailureReason;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.Model;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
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
    private final List<CitationVerifier> citations;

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
        String input = string(request, "input", 64);
        if (input == null || !input.matches("[0-9a-f]{64}")) throw refused("Give the call's input digest.");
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
        String branch = string(request, "branch", 255);
        if (branch != null && !branch.matches("[0-9]+[.][0-9]+(/[0-9]+[.][0-9]+)*"))
            throw refused("Give the branch as parallel and pipeline positions.");
        var effort = switch (string(request, "effort", 6)) {
            case null -> null;
            case "low" -> Effort.LOW;
            case "medium" -> Effort.MEDIUM;
            case "high" -> Effort.HIGH;
            default -> throw refused("Set reasoning effort to low, medium, or high.");
        };
        if (model == null && effort != null) throw refused("Only an agent has reasoning effort.");
        var begun = steps.begin(
                run.fence(),
                new ReviewSteps.Begin(
                        key,
                        input,
                        uuid(string(request, "parent", 36)),
                        kind,
                        string(request, "phase", 128),
                        branch,
                        string(request, "label", 512),
                        practice,
                        model,
                        effort,
                        asked(request.path("asked"))));
        return new BegunCall(begun.id(), begun.answer());
    }

    @PutMapping("/{id}/start")
    @ApiResponse(responseCode = "204", description = "The start is stored")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ReadsContext
    void start(SandboxRun run, @PathVariable UUID id) {
        requireReview(run);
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
        if (!request.isObject() || request.has("answer") == request.has("failure"))
            throw refused("Give either an answer or a failure.");
        var content = json.createObjectNode();
        var reason = request.has("answer") ? null : failure(request.path("failure"), content);
        if (reason == null) {
            var answer = ReviewStepContent.masked(request.path("answer"));
            limit(answer, STANDARD.answerBytes(), "Give a shorter answer. The limit is 128 KiB.");
            content.set("answer", answer);
            var places = json.createArrayNode();
            collectPlaces(answer, places);
            content.set("places", places);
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
                kept.putArray("reasons").add(ReviewStepContent.masked(why));
                kept.set("answer", ReviewStepContent.masked(entry.path("answer")));
                remaining -= bytes(kept) + 1;
                if (remaining < 0) {
                    refused.addObject()
                            .put("at", at)
                            .putNull("answer")
                            .putArray("reasons")
                            .add("The remaining refused answers were omitted.");
                    break;
                }
                refused.add(kept);
            }
        }
        content.set("refused", refused);
        content.put("refusedAnswers", total);
        if (request.has("searched")) content.set("searched", words(request.path("searched"), "search patterns"));
        if (request.has("tokens")) content.put("tokens", number(request.path("tokens"), "used tokens"));
        if (request.has("did")) content.set("did", did(request.path("did")));
        if (request.has("read")) content.set("read", read(request.path("read")));
        var answer = steps.end(run.fence(), id, new ReviewSteps.Finish(reason, content));
        return answer == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(answer);
    }

    @PutMapping("/{id}/log")
    @ApiResponse(responseCode = "204", description = "The log is stored")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ReadsContext
    void log(SandboxRun run, @PathVariable UUID id, @RequestBody JsonNode lines) {
        requireReview(run);
        var kept = json.createArrayNode();
        for (var line : list(lines, "log")) {
            kept.addObject()
                    .put("at", number(line.path("at"), "the time of a log line"))
                    .put("text", ReviewStepContent.masked(required(line, "text")));
        }
        limit(kept, LOG_BYTES, "Keep the workflow log within 64 KiB.");
        steps.log(run.fence(), id, kept);
    }

    private @Nullable JsonNode asked(JsonNode asked) {
        if (asked.isMissingNode()) return null;
        var prompt = required(asked, "prompt");
        var kept = json.createObjectNode().put("prompt", ReviewStepContent.masked(prompt));
        if (asked.has("data")) kept.set("data", ReviewStepContent.masked(asked.path("data")));
        if (asked.has("decides")) {
            if (!asked.path("decides").asBoolean(false)
                    || !asked.path("decides").isBoolean()) throw refused("Set decides to true for numbered items.");
            kept.put("decides", true);
        }
        var parts = kept.putArray("parts");
        for (var part : list(asked.path("parts"), "parts")) {
            var one = parts.addObject()
                    .put("title", ReviewStepContent.masked(required(part, "title")))
                    .put("characters", number(part.path("characters"), "part characters"));
            one.set("paths", words(part.path("paths"), "part paths"));
            one.set("sources", words(part.path("sources"), "part sources"));
        }
        if (bytes(kept) <= TRACE_BYTES) return kept;
        // The prompt is text. Keep a prefix and show that the remaining trace fields were omitted.
        kept.remove("data");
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
            String result = required(entry, "result");
            if (!Set.of("WHOLE", "PART", "ERROR").contains(result)) throw refused("Give the result of each tool call.");
            var tool = json.createObjectNode()
                    .put("at", at)
                    .put("tool", ReviewStepContent.masked(required(entry, "tool")))
                    .put("on", ReviewStepContent.masked(required(entry, "on")))
                    .put("result", result);
            remaining -= bytes(tool) + 1;
            if (remaining < 0) {
                kept.addObject()
                        .put("at", at)
                        .put("tool", "journal")
                        .put("on", "The remaining tool calls were omitted.")
                        .put("result", "PART");
                break;
            }
            kept.add(tool);
        }
        return kept;
    }

    private ObjectNode read(JsonNode value) {
        if (!value.isObject()) throw refused("Give what the workflow read by source.");
        var kept = json.createObjectNode();
        for (var entry : value.properties()) {
            var source = entry.getValue();
            String state = required(source, "state");
            boolean diffListed = state.equals("LISTED")
                    && citations.stream()
                            .flatMap(verifier -> verifier.kinds().stream().map(verifier::changeSource))
                            .filter(Objects::nonNull)
                            .anyMatch(change -> entry.getKey().equals(change.value()));
            if (!diffListed && !Set.of("WHOLE", "PART").contains(state))
                throw refused("Give the read state of each opened source.");
            var one = kept.putObject(ReviewStepContent.masked(entry.getKey())).put("state", state);
            if (source.has("leftOut")) one.put("leftOut", ReviewStepContent.masked(required(source, "leftOut")));
            if (source.has("gaps")) one.set("gaps", words(source.path("gaps"), "capture gaps"));
            if (source.has("searched")) one.set("searched", words(source.path("searched"), "search patterns"));
        }
        limit(kept, TRACE_BYTES, "Keep the list of sources that were read within 128 KiB.");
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

    private static void collectPlaces(JsonNode value, ArrayNode places) {
        if (ReviewStepContent.isPlace(value)) {
            for (var place : places) if (place.equals(value)) return;
            places.add(value);
        } else if (value.isObject() || value.isArray()) value.forEach(each -> collectPlaces(each, places));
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
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            throw refused("Invalid " + type.getSimpleName() + ".");
        }
    }

    private static void requireReview(SandboxRun run) {
        if (run.kind() != AgentRunKind.REVIEW) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
