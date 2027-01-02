package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.AssessmentPort.Check;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.AssessmentPort.StoredWorkVersion;
import de.tum.cit.aet.hephaestus.reviews.findings.spi.CheckHistoryQuery;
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

/** What Hephaestus observed in the work of the person of a personal session, as that person may read it now. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class PersonalChecks {
    private static final String CHANGED = "The work changed after this check.";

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
        int limit = Math.clamp(request.path("limit").asInt(20), 1, CheckHistoryQuery.MAX_LIMIT - 1);
        var history = assessments.checks(workspace, account, since, limit);
        var lines = new ArrayList<String>();
        for (var check : history.entries()) lines.add(line(check));
        if (history.withheld() > 0) lines.add(history.withheld() + " more cannot be read now.");
        else if (lines.isEmpty()) lines.add("No check that this person may read.");
        if (history.hasMore())
            lines.add(
                    limit < CheckHistoryQuery.MAX_LIMIT - 1
                            ? "There are older ones. Ask with a larger limit."
                            : "There are older ones. This list cannot show them.");
        return named(answer(true, String.join("\n", lines)), history.entries());
    }

    private JsonNode one(long workspace, long account, String id) {
        UUID checkId;
        try {
            checkId = UUID.fromString(id);
        } catch (IllegalArgumentException invalid) {
            return answer(false, "No check has this id.");
        }
        // One answer for a check that is gone, that is not this person's and that never was.
        return assessments
                .quotedCheck(workspace, account, checkId)
                .map(check -> named(answer(true, words(check)), List.of(check)))
                .orElseGet(() -> answer(false, "No check has this id."));
    }

    /** Names the work that the text is about, so the end of other work leaves Hephaestus's answer. */
    private static JsonNode named(ObjectNode answer, List<Check> checks) {
        if (checks.stream().allMatch(check -> check.itemId() != null)) {
            var items = answer.putArray("items");
            checks.stream()
                    .map(check -> Long.toString(Objects.requireNonNull(check.itemId())))
                    .distinct()
                    .forEach(items::add);
        }
        return answer;
    }

    private static ObjectNode answer(boolean found, String text) {
        return JsonNodeFactory.instance.objectNode().put("found", found).put("text", text);
    }

    private static String practice(Check check) {
        return check.practiceName() == null ? check.practiceSlug() : check.practiceName();
    }

    private static String line(Check check) {
        var work = check.work();
        var line = new StringBuilder("- ")
                .append(check.checkId())
                .append(": \"")
                .append(practice(check))
                .append("\" ")
                .append(check.outcome().name())
                .append(", ")
                .append(check.recordedAt())
                .append(", on ");
        if (work == null) line.append("work that the person cannot open now");
        else line.append(work.name()).append(work.number() == null ? "" : " #" + work.number());
        if (check.lapsed() != null) line.append(" (no longer holds)");
        if (check.summary() != null) line.append(": ").append(check.summary());
        return line.toString();
    }

    /** The check in words. Its evidence holds only the quotes that the person may open now. */
    static String words(Check check) {
        var lines = new ArrayList<String>();
        lines.add("Check of the practice \"" + practice(check) + "\": "
                + check.outcome().name());
        var lapsed = check.lapsed();
        if (lapsed != null)
            lines.add(
                    switch (lapsed) {
                        case MARKED_INCORRECT -> "An admin marked this check incorrect.";
                        case NEWER_CHECK -> "A newer check replaces this one.";
                        case WORK_GONE, WORK_CHANGED -> CHANGED;
                    });
        else if (check.storedWorkVersion() == StoredWorkVersion.DIFFERENT) lines.add(CHANGED);
        if (check.summary() != null) lines.add(check.summary());
        if (check.explanation() != null) lines.add(check.explanation());
        for (var problem : check.problems())
            lines.add("Problem: " + problem.summary()
                    + (problem.path() == null
                            ? ""
                            : " (" + problem.path() + (problem.startLine() == null ? "" : ":" + problem.startLine())
                                    + ")"));
        for (var question : check.openQuestions()) lines.add("Open question: " + question);
        if (check.evidence() != null) lines.add("Evidence: " + check.evidence());
        return String.join("\n", lines);
    }
}
