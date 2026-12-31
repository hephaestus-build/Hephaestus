package de.tum.cit.aet.hephaestus.mentoring.together;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The JSON of {@code runtime/src/together/contract.ts}: how the door reads a request and writes an answer. */
final class PlanJson {
    private static final Pattern WORD_START = Pattern.compile("_([a-z])");

    private PlanJson() {}

    /** The plan of an item as a session sees it. */
    static void write(ObjectNode item, Picture plan, long workspaceId) {
        item.put("n", plan.n());
        item.put("revision", plan.revision());
        ArrayNode problems = item.putArray("problems");
        for (Problem problem : plan.problems()) {
            problem(problems.addObject(), problem, plan.entries());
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
            Entry.Because because = entry.because();
            putIfPresent(one, "because", because == null ? null : lower(because));
        }
        ArrayNode advice = item.putArray("advice");
        for (Advice word : plan.advice()) {
            ObjectNode one = advice.addObject();
            one.put("mentor", Sessions.mentor(workspaceId, word.person()));
            one.put("person", People.person(word.person()));
            one.put("kind", lower(word.kind()));
            putIfPresent(one, "text", word.text());
            putIfPresent(one, "until", word.until());
            one.put("n", word.n());
        }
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
            ArrayNode news = one.putArray("news");
            refused.news().forEach(piece -> news.add(news(piece)));
        }
        return one;
    }

    static ObjectNode news(News piece) {
        ObjectNode one = JsonNodeFactory.instance.objectNode();
        one.put("n", piece.n());
        one.put("id", piece.id());
        one.put("what", piece.what());
        ArrayNode touches = one.putArray("touches");
        piece.touches().forEach(touches::add);
        one.put("stops", lower(piece.stops()));
        putIfPresent(one, "by", piece.by());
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
