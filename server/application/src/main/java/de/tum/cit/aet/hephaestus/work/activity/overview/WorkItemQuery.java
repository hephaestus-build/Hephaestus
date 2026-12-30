package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * One question about work. The list, its counts and its durations read the same value, so a number and the list behind
 * it cannot differ. An unknown key is refused: to ignore it would widen the list behind a number.
 *
 * @param values one value for each key, in the order of the keys
 */
record WorkItemQuery(SortedMap<String, String> values) {
    static final String PULL_REQUEST = ScmItemEvents.PULL_REQUEST.value();
    static final String ISSUE = ScmItemEvents.ISSUE.value();

    private static final Set<String> KEYS = Set.of(
            "place",
            "person",
            "role",
            "from",
            "to",
            "tool",
            "kind",
            "state",
            "stage",
            "waits",
            "waitsFor",
            "olderThan",
            "lane",
            "url",
            "release",
            "outside",
            "activity",
            "measure",
            "verdict",
            "codeReview");
    /** The stored work has no fact that answers these. A page hides their marks until one does. */
    private static final Set<String> UNANSWERED = Set.of("release", "outside", "activity", "verdict", "codeReview");

    private static final Map<String, Set<String>> VALUES = Map.of(
            "role", Set.of("author", "reviewer", "reviewed", "assignee"),
            "stage", Set.of("opened", "review", "merged"),
            "waits", Set.of("review", "author", "checks"),
            "lane", Set.of("draft", "changes", "failed", "review", "merge", "none", "open"),
            "measure", Set.of("first-review", "merge"));
    private static final Map<String, Set<String>> UNANSWERED_VALUES =
            Map.of("role", Set.of("participant"), "stage", Set.of("released"), "waits", Set.of("answer"));

    WorkItemQuery {
        values = Collections.unmodifiableSortedMap(new TreeMap<>(values));
    }

    /**
     * @param beside the keys of the request that are not part of the question, such as the cursor
     */
    static WorkItemQuery parse(Map<String, List<String>> parameters, Set<String> beside) {
        var values = new TreeMap<String, String>();
        parameters.forEach((key, given) -> {
            if (beside.contains(key)) return;
            if (!KEYS.contains(key)) throw new InvalidInputException("Work has no such filter. Check the address.");
            if (given.size() != 1
                    || given.getFirst().isBlank()
                    || given.getFirst().length() > 2048)
                throw new InvalidInputException("Give the filter " + key + " one value.");
            // A tool has one form, its stored code, so that one question has one text.
            values.put(key, key.equals("tool") ? given.getFirst().toUpperCase(Locale.ROOT) : given.getFirst());
        });
        var query = new WorkItemQuery(values);
        query.check();
        return query;
    }

    private void check() {
        for (var key : values.keySet()) {
            if (UNANSWERED.contains(key)) throw unanswered(key);
            String value = values.get(key);
            if (UNANSWERED_VALUES.getOrDefault(key, Set.of()).contains(value)) throw unanswered(key + "=" + value);
            var allowed = VALUES.get(key);
            if (allowed != null && !allowed.contains(value))
                throw new InvalidInputException(
                        "Choose " + key + " from " + allowed.stream().sorted().collect(Collectors.joining(", ")) + ".");
        }
        if (!codeHost()) {
            // Only its tool can say who may open a thread, a document or a board, so no stored fact filters them.
            if (!Set.of("tool", "kind").containsAll(values.keySet()))
                throw new InvalidInputException("Ask for threads, documents and boards with their tool or kind alone.");
            if (!String.valueOf(values.getOrDefault("tool", "tool")).matches("[A-Z_]{1,48}")
                    || String.valueOf(values.getOrDefault("kind", "kind")).length() > 64)
                throw new InvalidInputException("Give the tool and the kind as the list of tools gives them.");
        }
        if (has("waitsFor") && !"review".equals(get("waits")))
            throw new InvalidInputException("Use waitsFor with waits=review.");
        if (has("olderThan")) {
            // Only a review request has a stored time. The time since a failed check or a requested change is not
            // stored.
            if (!"review".equals(get("waits"))) throw new InvalidInputException("Use olderThan with waits=review.");
            // ADR 0202 rule 3: the age of a request is a fact of the work. It never selects the work of another person.
            if (!"me".equals(values.getOrDefault("waitsFor", "me"))
                    || !"me".equals(values.getOrDefault("person", "me")))
                throw new InvalidInputException("The age of a review request is not a filter for another person.");
            olderThan();
        }
        if (changesOnly() && ISSUE.equals(get("kind")))
            throw new InvalidInputException(
                    "Only a pull request or a merge request has a stage, a wait, a lane or a measure.");
        String state = get("state");
        if (state != null && !state.matches("[a-z_]{1,32}"))
            throw new InvalidInputException("Give the state as the tool's own code in lower case.");
        if (has("to") && !has("from")) throw new InvalidInputException("Give from with to.");
        if (has("from")) {
            if (!has("to")) throw new InvalidInputException("Give to with from.");
            if (!day("to").isAfter(day("from"))) throw new InvalidInputException("Choose a to after from.");
        }
    }

    private static InvalidInputException unanswered(String filter) {
        return new InvalidInputException("Work cannot be filtered by " + filter + " yet.");
    }

    boolean has(String key) {
        return values.containsKey(key);
    }

    @Nullable
    String get(String key) {
        return values.get(key);
    }

    /**
     * Whether the stored pull requests, merge requests and issues answer this question. They also answer a question
     * that names no tool and no kind. Other work is read from its tool and cannot be counted.
     */
    boolean codeHost() {
        return Set.of("GITHUB", "GITLAB").contains(values.getOrDefault("tool", "GITHUB"))
                && Set.of(PULL_REQUEST, ISSUE).contains(values.getOrDefault("kind", ISSUE));
    }

    /** Whether every answer is a pull request or a merge request. */
    boolean changesOnly() {
        return has("stage") || has("waits") || has("lane") || has("measure") || PULL_REQUEST.equals(get("kind"));
    }

    LocalDate day(String key) {
        try {
            return LocalDate.parse(String.valueOf(get(key)));
        } catch (DateTimeException e) {
            throw new InvalidInputException("Give " + key + " as a day, such as 2026-12-28.", e);
        }
    }

    Duration olderThan() {
        try {
            var age = Duration.parse(String.valueOf(get("olderThan")));
            if (age.isNegative() || age.isZero() || age.toDays() > 3660) throw new DateTimeException("out of range");
            return age;
        } catch (DateTimeException e) {
            throw new InvalidInputException("Give olderThan as a duration, such as P7D.", e);
        }
    }

    WorkItemQuery with(String key, String value) {
        var changed = new TreeMap<>(values);
        changed.put(key, value);
        return new WorkItemQuery(changed);
    }

    WorkItemQuery without(String key) {
        var changed = new TreeMap<>(values);
        changed.remove(key);
        return new WorkItemQuery(changed);
    }

    /** The one text of this question: keys in order, values percent-encoded. A client passes it on unchanged. */
    String text() {
        return values.entrySet().stream()
                .map(entry -> entry.getKey() + "="
                        + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8)
                                .replace("+", "%20"))
                .collect(Collectors.joining("&"));
    }
}
