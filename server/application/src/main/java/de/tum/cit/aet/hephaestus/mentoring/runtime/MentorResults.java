package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort.Observation;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort.StoredWorkVersion;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** What Hephaestus observed in the work of the person of a Mentor, as that person may read it now. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class MentorResults {
    private static final String CHANGED = "The work changed after this observation.";

    private final AssessmentPort assessments;

    /** Asks the tools of the work, so the caller holds no transaction. */
    JsonNode read(long workspace, long account, JsonNode request) {
        return switch (SessionCalls.text(request, "op")) {
            case "list" -> list(workspace, account, request);
            case "one" -> one(workspace, account, SessionCalls.text(request, "id"));
            default -> throw new IllegalArgumentException("Unknown operation");
        };
    }

    private JsonNode list(long workspace, long account, JsonNode request) {
        Instant since = Instant.EPOCH;
        try {
            if (request.hasNonNull("since")) since = Instant.parse(SessionCalls.text(request, "since"));
        } catch (DateTimeParseException invalid) {
            return answer(false, "Give since as a time, such as 2026-01-31T00:00:00Z.");
        }
        int limit = Math.clamp(request.path("limit").asInt(20), 1, ResultHistoryQuery.MAX_LIMIT - 1);
        var history = assessments.observations(workspace, account, since, limit);
        var lines = new ArrayList<String>();
        for (var observation : history.entries()) lines.add(line(observation));
        if (history.withheld() > 0) lines.add(history.withheld() + " more cannot be read now.");
        else if (lines.isEmpty()) lines.add("No observation that this person may read.");
        if (history.hasMore())
            lines.add(
                    limit < ResultHistoryQuery.MAX_LIMIT - 1
                            ? "There are older ones. Ask with a larger limit."
                            : "There are older ones. This list cannot show them.");
        return named(answer(true, String.join("\n", lines)), history.entries());
    }

    private JsonNode one(long workspace, long account, String id) {
        UUID result;
        try {
            result = UUID.fromString(id);
        } catch (IllegalArgumentException invalid) {
            return answer(false, "No observation has this id.");
        }
        // One answer for an observation that is gone, that is not this person's and that never was.
        return assessments
                .quotedObservation(workspace, account, result)
                .map(observation -> named(answer(true, words(observation)), List.of(observation)))
                .orElseGet(() -> answer(false, "No observation has this id."));
    }

    /** Names the work that the text is about, so the end of other work leaves the Mentor's answer. */
    private static JsonNode named(ObjectNode answer, List<Observation> observations) {
        if (observations.stream().allMatch(observation -> observation.itemId() != null)) {
            var items = answer.putArray("items");
            observations.stream()
                    .map(observation -> Long.toString(Objects.requireNonNull(observation.itemId())))
                    .distinct()
                    .forEach(items::add);
        }
        return answer;
    }

    private static ObjectNode answer(boolean found, String text) {
        return JsonNodeFactory.instance.objectNode().put("found", found).put("text", text);
    }

    private static String practice(Observation observation) {
        return observation.practiceName() == null ? observation.practiceSlug() : observation.practiceName();
    }

    private static String line(Observation observation) {
        var work = observation.work();
        var line = new StringBuilder("- ")
                .append(observation.resultId())
                .append(": \"")
                .append(practice(observation))
                .append("\" ")
                .append(observation.outcome().name())
                .append(", ")
                .append(observation.recordedAt())
                .append(", on ");
        if (work == null) line.append("work that the person cannot open now");
        else line.append(work.name()).append(work.number() == null ? "" : " #" + work.number());
        if (observation.lapsed() != null) line.append(" (no longer holds)");
        if (observation.summary() != null) line.append(": ").append(observation.summary());
        return line.toString();
    }

    /** The observation in words. Its evidence holds only the quotes that the person may open now. */
    static String words(Observation observation) {
        var lines = new ArrayList<String>();
        lines.add("Observation of the practice \"" + practice(observation) + "\": "
                + observation.outcome().name());
        var lapsed = observation.lapsed();
        if (lapsed != null)
            lines.add(
                    switch (lapsed) {
                        case MARKED_INCORRECT -> "An admin marked this observation incorrect.";
                        case NEWER_RESULT -> "A newer observation replaces this one.";
                        case WORK_GONE, WORK_CHANGED -> CHANGED;
                    });
        else if (observation.storedWorkVersion() == StoredWorkVersion.DIFFERENT) lines.add(CHANGED);
        if (observation.summary() != null) lines.add(observation.summary());
        if (observation.explanation() != null) lines.add(observation.explanation());
        for (var problem : observation.problems())
            lines.add("Problem: " + problem.summary()
                    + (problem.path() == null
                            ? ""
                            : " (" + problem.path() + (problem.startLine() == null ? "" : ":" + problem.startLine())
                                    + ")"));
        for (var question : observation.openQuestions()) lines.add("Open question: " + question);
        if (observation.evidence() != null) lines.add("Evidence: " + observation.evidence());
        return String.join("\n", lines);
    }
}
