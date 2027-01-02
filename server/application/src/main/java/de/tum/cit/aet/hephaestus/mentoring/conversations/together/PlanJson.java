package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The JSON of {@code runtime/src/mentoring/sessions/together/contract.ts}: how the door reads a request and writes an answer. */
final class PlanJson {
    private static final Pattern WORD_START = Pattern.compile("_([a-z])");

    private PlanJson() {}

    /** The plan of an item as a session sees it. */
    static void write(ObjectNode item, Picture plan, OnWork.@Nullable View work) {
        item.put("n", plan.n());
        item.put("revision", plan.revision());
        ArrayNode problems = item.putArray("problems");
        for (Problem problem : plan.problems()) {
            ObjectNode one = problems.addObject();
            problem(one, problem, plan.entries());
            OnWork.Finding finding = work == null ? null : work.findings().get(problem.id());
            if (finding != null) {
                finding(one.putObject("finding"), finding);
            }
        }
        ArrayNode entries = item.putArray("entries");
        for (Entry entry : plan.entries()) {
            ObjectNode one = entries.addObject();
            one.put("key", entry.key().text());
            one.put("problem", entry.key().problem().toString());
            one.put("person", entry.key().person());
            one.put("place", lower(entry.key().place()));
            one.put("state", lower(entry.state()));
            putIfPresent(one, "held", entry.held());
            putIfPresent(one, "receipt", entry.receipt());
            putIfTrue(one, "owes", entry.owes());
            putIfTrue(one, "tookBack", entry.tookBack());
            putIfTrue(one, "unsure", entry.unsure());
            putIfTrue(one, "elsewhere", entry.elsewhere());
            putIfPresent(one, "reason", entry.reason());
            putIfPresent(one, "blocked", work == null ? null : work.blocked().get(entry.key()));
            Entry.Because because = entry.because();
            putIfPresent(one, "because", because == null ? null : lower(because));
        }
    }

    private static void finding(ObjectNode one, OnWork.Finding finding) {
        one.put("practice", finding.practice());
        one.put("commentAtPlace", finding.commentAtPlace());
        one.put("severity", finding.severity());
        one.put("statement", finding.statement());
        putIfPresent(one, "why", finding.why());
        putIfPresent(one, "nextStep", finding.nextStep());
        ArrayNode quotes = one.putArray("quotes");
        for (OnWork.Quote quote : finding.quotes()) {
            ObjectNode at = quotes.addObject();
            putIfPresent(at, "path", quote.path());
            if (quote.line() != null) {
                at.put("line", quote.line());
            }
            at.put("text", quote.text());
        }
    }

    /** What the session wants to send, as {@code say} of the contract writes it. */
    static ItemSends.Send send(JsonNode request) {
        List<ItemSends.Note> notes = new ArrayList<>();
        for (JsonNode note : request.path("notes")) {
            JsonNode anchor = note.required("anchor");
            notes.add(new ItemSends.Note(
                    note.required("text").asString(),
                    new Where(anchor.required("path").asString(), number(anchor, "line"), number(anchor, "end"))));
        }
        List<EntryKey> covers = new ArrayList<>();
        request.required("covers").forEach(entry -> covers.add(EntryKey.parse(entry.asString())));
        List<String> dependsOn = new ArrayList<>();
        request.required("dependsOn").forEach(touch -> dependsOn.add(touch.asString()));
        Map<EntryKey, String> words = new LinkedHashMap<>();
        request.path("words")
                .properties()
                .forEach(one ->
                        words.put(EntryKey.parse(one.getKey()), one.getValue().asString()));
        return new ItemSends.Send(
                request.required("key").asString(),
                request.required("by").asString(),
                switch (request.required("kind").asString()) {
                    case "tell" -> Intent.Kind.TELL;
                    case "takeBack" -> Intent.Kind.TAKE_BACK;
                    default -> throw new IllegalArgumentException("invalid");
                },
                List.copyOf(new LinkedHashSet<>(covers)),
                dependsOn,
                request.required("seen").asLong(),
                request.required("text").asString(),
                notes,
                words,
                looked(request));
    }

    /** Without this field the sender cannot say what it had looked at. */
    private static @Nullable Set<String> looked(JsonNode request) {
        JsonNode names = request.get("looked");
        if (names == null) return null;
        Set<String> looked = new HashSet<>();
        names.forEach(name -> looked.add(name.asString()));
        return Set.copyOf(looked);
    }

    private static @Nullable Integer number(JsonNode at, String field) {
        JsonNode value = at.get(field);
        return value == null || value.isNull() ? null : Integer.valueOf(value.asInt());
    }

    static void intent(ObjectNode one, Intent intent) {
        one.put("key", intent.key());
        one.put("by", intent.by());
        one.put("kind", lower(intent.kind()));
        ArrayNode covers = one.putArray("covers");
        intent.covers().forEach(key -> covers.add(key.text()));
        ArrayNode parts = one.putArray("parts");
        intent.parts().forEach(some -> {
            ArrayNode names = parts.addArray();
            some.forEach(names::add);
        });
        ArrayNode dependsOn = one.putArray("dependsOn");
        intent.dependsOn().forEach(dependsOn::add);
        one.put("seen", intent.seen());
        one.put("state", lower(intent.state()));
        putIfPresent(one, "reason", intent.reason());
        putIfPresent(one, "receipt", intent.receipt());
    }

    /** A problem of the plan, with the people whom the plan tells it. */
    static void problem(ObjectNode one, Problem problem, List<Entry> entries) {
        one.put("id", problem.id().toString());
        ArrayNode people = one.putArray("people");
        entries.stream()
                .filter(entry -> entry.key().problem().equals(problem.id()))
                .map(entry -> entry.key().person())
                .distinct()
                .forEach(people::add);
        if (problem.personal()) {
            one.put("personal", true);
        }
        if (problem.serious()) {
            one.put("serious", true);
        }
        if (!problem.where().isEmpty()) {
            ArrayNode where = one.putArray("where");
            for (Where place : problem.where()) {
                ObjectNode at = where.addObject();
                at.put("path", place.path());
                if (place.line() != null) {
                    at.put("line", place.line());
                }
                if (place.end() != null) {
                    at.put("end", place.end());
                }
            }
        }
        if (!problem.names().isEmpty()) {
            ArrayNode names = one.putArray("names");
            problem.names().forEach(names::add);
        }
        one.put("state", lower(problem.state()));
        one.put("version", problem.version());
        one.put("revision", problem.revision());
    }

    /** What every step on a plan answers: the item's number, or why it was refused with the unread news. */
    static ObjectNode answer(Answer<?> answer) {
        ObjectNode one = JsonNodeFactory.instance.objectNode();
        one.put("ok", answer instanceof Answer.Done<?>);
        one.put("n", answer.n());
        if (answer instanceof Answer.Refused<?> refused) {
            one.put("reason", lower(refused.reason()));
            putIfPresent(one, "why", refused.why());
            ArrayNode news = one.putArray("news");
            refused.news().forEach(piece -> news.add(news(piece)));
        }
        return one;
    }

    static ObjectNode news(News piece) {
        ObjectNode one = JsonNodeFactory.instance.objectNode();
        one.put("n", piece.n());
        one.put("what", piece.what());
        ArrayNode touches = one.putArray("touches");
        // A person asks for quiet in private, so the touch and the session behind it stay here.
        piece.touches().stream().filter(touch -> !touch.startsWith("quiet:")).forEach(touches::add);
        one.put("stops", lower(piece.stops()));
        String by = piece.by();
        putIfPresent(one, "by", by == null || Sessions.itemOf(by) == null ? null : by);
        return one;
    }

    static ObjectNode ok() {
        return JsonNodeFactory.instance.objectNode().put("ok", true);
    }

    /** The name as the contract writes it: {@code NOT_IN_TEXT} is {@code notInText}. */
    static String lower(Enum<?> value) {
        String name = value.name().toLowerCase(Locale.ROOT);
        return WORD_START.matcher(name).replaceAll(start -> start.group(1).toUpperCase(Locale.ROOT));
    }

    private static void putIfPresent(ObjectNode node, String field, @Nullable String value) {
        if (value != null) {
            node.put(field, value);
        }
    }

    private static void putIfTrue(ObjectNode node, String field, boolean value) {
        if (value) {
            node.put(field, true);
        }
    }

    static Entry.@Nullable Because because(@Nullable String name) {
        if (name == null) {
            return null;
        }
        for (Entry.Because one : Entry.Because.values()) {
            if (lower(one).equals(name)) {
                return one;
            }
        }
        throw new IllegalArgumentException("invalid");
    }

    /** A time, or a day, which begins at midnight UTC. */
    static Instant time(String text) {
        try {
            return text.contains("T")
                    ? OffsetDateTime.parse(text).toInstant()
                    : LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("invalid", e);
        }
    }

    static @Nullable String text(JsonNode request, String field) {
        JsonNode value = request.get(field);
        return value == null || value.isNull() ? null : value.asString();
    }

    static long item(JsonNode id) {
        try {
            return Long.parseLong(id.asString());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("invalid", e);
        }
    }
}
