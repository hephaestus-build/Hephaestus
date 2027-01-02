package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Opened;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.OwnCheck;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** What the Reviews said about the work of the person of a personal session, as that person may read it now. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class PersonalChecks {
    private static final String CHANGED = "The work changed after this check.";

    private final OwnChecks checks;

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
        int limit = Math.clamp(request.path("limit").asInt(20), 1, OwnChecks.MAX);
        var newest = checks.newest(workspace, account, since, limit);
        var lines = new ArrayList<String>();
        for (var check : newest.checks()) lines.add(line(check));
        if (newest.withheld() > 0) lines.add(newest.withheld() + " more cannot be read now.");
        else if (lines.isEmpty()) lines.add("No check that this person may read.");
        if (newest.hasMore())
            lines.add(
                    limit < OwnChecks.MAX
                            ? "There are older ones. Ask with a larger limit."
                            : "There are older ones. This list cannot show them.");
        return named(answer(true, String.join("\n", lines)), newest.checks());
    }

    private JsonNode one(long workspace, long account, String id) {
        UUID checkId;
        try {
            checkId = UUID.fromString(id);
        } catch (IllegalArgumentException invalid) {
            return answer(false, "No check has this id.");
        }
        // One answer for a check that is gone, that is not this person's and that never was.
        return checks.oneForConversation(workspace, account, checkId)
                .map(opened -> named(answer(true, words(opened)), List.of(opened.check())))
                .orElseGet(() -> answer(false, "No check has this id."));
    }

    /** Names the work that the text is about, so the end of other work leaves Hephaestus's answer. */
    private static JsonNode named(ObjectNode answer, List<OwnCheck> checks) {
        var items = answer.putArray("items");
        checks.stream().map(check -> Long.toString(check.itemId())).distinct().forEach(items::add);
        return answer;
    }

    private static ObjectNode answer(boolean found, String text) {
        return JsonNodeFactory.instance.objectNode().put("found", found).put("text", text);
    }

    /** The question with what was answered. */
    private static String result(OwnCheck check) {
        return "\"" + check.question() + "\" " + check.outcome().name()
                + (check.answer() == null ? "" : " (" + check.answer() + ")");
    }

    private static String line(OwnCheck check) {
        var work = check.work();
        return "- " + check.id() + ": " + result(check) + ", " + check.recordedAt() + ", on "
                + (work == null ? "work that the person cannot open now" : work.name())
                + (check.ended() == null ? "" : " (no longer holds)")
                + (check.explanation() == null ? "" : ": " + check.explanation());
    }

    /** The check in words. It holds only the quotes that the person may open now. */
    static String words(Opened opened) {
        var check = opened.check();
        var lines = new ArrayList<String>();
        lines.add("Check: " + result(check));
        if (!check.practices().isEmpty()) lines.add("Practices: " + String.join(", ", check.practices()));
        var ended = check.ended();
        if (ended != null)
            lines.add(
                    switch (ended) {
                        case CORRECTED -> "A person corrected this check.";
                        case REPLACED -> "A newer check replaces this one.";
                        case WORK_CHANGED -> CHANGED;
                        case NO_LONGER_ASKED -> "Reviews no longer ask this question.";
                    });
        else if (opened.workChanged()) lines.add(CHANGED);
        if (check.explanation() != null) lines.add(check.explanation());
        for (var finding : opened.findings())
            lines.add("Finding: " + finding.statement()
                    + (finding.explanation() == null ? "" : " " + finding.explanation()));
        for (var quote : opened.quotes())
            lines.add("Quote"
                    + (quote.partKey() == null
                            ? ""
                            : " (" + quote.partKey() + (quote.from() == null ? "" : ":" + quote.from()) + ")")
                    + ": " + quote.words());
        return String.join("\n", lines);
    }
}
