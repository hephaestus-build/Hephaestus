package de.tum.cit.aet.hephaestus.context.queries.activity.overview;

import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * One question about work. The list, its counts and its durations read the same value, so a number and the list behind
 * it cannot differ. An unknown key is refused: to ignore it would widen the list behind a number.
 *
 * @param values the choices of each key. Several choices of one key widen it, and each further key narrows
 * @param tool the address of a tool that asks; null at an address of all tools
 */
record WorkItemQuery(
        SortedMap<String, List<String>> values, @Nullable ToolWork tool) {
    static final String ACTIVITY = "activity";
    /** Asked through a team of the reader, and not by name. */
    static final String TEAM_REVIEWER = "team-reviewer";

    private static final int MAX_CHOICES = 50;
    private static final int MAX_DAYS = 400;

    private static final Set<String> SEVERAL =
            Set.of("tool", "type", "status", "person", "repository", "project", "team", "group");
    private static final Set<String> ONE = Set.of("of", "role", "stage", "from", "to", "measure", "event", "q");
    /** The keys that name a place. */
    private static final Set<String> PLACES = Set.of("repository", "project", "team", "group");
    /** What a tool can say about its activity. The other keys are facts that only stored work has. */
    private static final Set<String> OF_ACTIVITY =
            Set.of("of", "tool", "type", "person", "repository", "project", "team", "group", "from", "to", "event");

    /** What the address of a tool says already, or what is not about stored work. */
    private static final Set<String> NOT_OF_TOOL = Set.of("tool", "type", "of", "event");

    private static final Set<String> OF_CHANGES = Set.of("draft", "changes", "failed", "review", "merge", "merged");
    private static final Map<String, Set<String>> VALUES = Map.of(
            "of", Set.of("items", ACTIVITY),
            "role", Set.of("author", "reviewer", TEAM_REVIEWER, "reviewed", "assignee"),
            "stage", Set.of("opened", "review", "merged"),
            "status", Set.of("draft", "changes", "failed", "review", "merge", "open", "merged", "closed"),
            "measure", Set.of("first-review", "merge"));

    WorkItemQuery {
        values = Collections.unmodifiableSortedMap(new TreeMap<>(values));
    }

    WorkItemQuery(SortedMap<String, List<String>> values) {
        this(values, null);
    }

    /** @param beside the keys of the request that are not part of the question, such as the cursor */
    static WorkItemQuery parse(Map<String, List<String>> parameters, Set<String> beside) {
        return parse(parameters, beside, null);
    }

    /** The question at the address of a tool. Its type is known, and a filter of another tool is unknown there. */
    static WorkItemQuery parse(Map<String, List<String>> parameters, Set<String> beside, @Nullable ToolWork tool) {
        var values = new TreeMap<String, List<String>>();
        parameters.forEach((key, given) -> {
            if (beside.contains(key)) return;
            boolean several = SEVERAL.contains(key) || (tool != null && tool.own(key));
            boolean known = tool == null || tool.takes(key) || !(PLACES.contains(key) || NOT_OF_TOOL.contains(key));
            if (!known || (!several && !ONE.contains(key)))
                throw new InvalidInputException("Work has no such filter. Check the address.");
            if (given.isEmpty()
                    || given.size() > (several ? MAX_CHOICES : 1)
                    || given.stream().anyMatch(value -> value.isBlank() || value.length() > 256))
                throw new InvalidInputException("Give the filter " + key + " "
                        + (several ? "from 1 to " + MAX_CHOICES + " values." : "one value."));
            // One question has one text, whatever the order of its choices.
            // The list of tools has them in upper case, and an address in lower case.
            values.put(
                    key,
                    given.stream()
                            .map(value -> key.equals("tool") ? value.toLowerCase(Locale.ROOT) : value)
                            .distinct()
                            .sorted()
                            .toList());
        });
        values.remove("of", List.of("items"));
        if (tool != null) values.put("type", List.of(tool.type().value()));
        var query = new WorkItemQuery(values, tool);
        query.check();
        return query;
    }

    private void check() {
        values.forEach((key, given) -> {
            var allowed = VALUES.get(key);
            if (allowed != null && !allowed.containsAll(given))
                throw new InvalidInputException(
                        "Choose " + key + " from " + allowed.stream().sorted().collect(Collectors.joining(", ")) + ".");
        });
        if (has("from") != has("to")) throw new InvalidInputException("Give from and to together.");
        if (has("from") && !day("to").isAfter(day("from"))) throw new InvalidInputException("Choose a to after from.");
        if (has("event") && !ofActivity()) throw new InvalidInputException("Give event only with of=activity.");
        if (tool != null && has("from") && days() > MAX_DAYS)
            throw new InvalidInputException("Choose a period of at most " + MAX_DAYS + " days.");
        if (ofActivity()) {
            if (!OF_ACTIVITY.containsAll(values.keySet()))
                throw new InvalidInputException("Activity takes only the filters "
                        + OF_ACTIVITY.stream().sorted().collect(Collectors.joining(", ")) + ".");
            if (!has("from")) throw new InvalidInputException("Give activity a period with from and to.");
            if (days() > MAX_DAYS) throw new InvalidInputException("Choose a period of at most " + MAX_DAYS + " days.");
        }
    }

    boolean has(String key) {
        return values.containsKey(key);
    }

    /** The value of a key that takes one. */
    @Nullable
    String get(String key) {
        var given = values.get(key);
        return given == null ? null : given.getFirst();
    }

    List<String> all(String key) {
        return values.getOrDefault(key, List.of());
    }

    /** Whether the question is about what happened in the period, and not about the work that is stored now. */
    boolean ofActivity() {
        return has("of");
    }

    /** Whether the question names a place, so that only work in a repository or project answers it. */
    boolean placed() {
        return values.keySet().stream().anyMatch(this::isPlace);
    }

    private boolean isPlace(String key) {
        return PLACES.contains(key) || (tool != null && tool.places().containsKey(key));
    }

    boolean ofTeamRequests() {
        return TEAM_REVIEWER.equals(get("role"));
    }

    /** Whether every answer is a pull request or a merge request. */
    boolean changesOnly() {
        return (has("stage") && !(tool != null && "opened".equals(get("stage"))))
                || has("measure")
                || Set.of("reviewer", TEAM_REVIEWER, "reviewed").contains(String.valueOf(get("role")))
                || (has("status") && OF_CHANGES.containsAll(all("status")));
    }

    /** The first moment of the period. */
    Instant start() {
        return day("from").atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    /** The first moment after the period. */
    Instant end() {
        return day("to").atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    LocalDate day(String key) {
        try {
            var day = LocalDate.parse(String.valueOf(get(key)));
            if (day.getYear() < 1970 || day.getYear() > 9999) throw new DateTimeException("out of range");
            return day;
        } catch (DateTimeException e) {
            throw new InvalidInputException("Give " + key + " as a day, such as 2026-12-28.", e);
        }
    }

    long days() {
        return ChronoUnit.DAYS.between(day("from"), day("to"));
    }

    WorkItemQuery onlyPlaces() {
        var places = new TreeMap<>(values);
        places.keySet().removeIf(key -> !isPlace(key));
        return new WorkItemQuery(places, tool);
    }

    /** The places that the reader's access decides, without the teams and groups. */
    WorkItemQuery onlyRepositories() {
        var places = new TreeMap<>(onlyPlaces().values());
        places.keySet().removeAll(Set.of("team", "group"));
        return new WorkItemQuery(places, tool);
    }

    @Nullable
    WorkItemQuery open(boolean issues) {
        var statuses = (has("status")
                        ? all("status")
                        : issues ? List.of("open") : List.of("changes", "draft", "failed", "merge", "open", "review"))
                .stream()
                        .filter(status -> !status.equals("closed") && !status.equals("merged"))
                        .toList();
        if (statuses.isEmpty() || (issues && !statuses.contains("open"))) return null;
        var changed = new TreeMap<>(values);
        changed.put("status", statuses);
        return new WorkItemQuery(changed, tool);
    }

    WorkItemQuery with(String key, String value) {
        var changed = new TreeMap<>(values);
        changed.put(key, List.of(value));
        return new WorkItemQuery(changed, tool);
    }

    /** The question of one group: the list takes it and gives exactly the counted items. */
    WorkItemQuery narrowed(Map<String, String> by) {
        var result = this;
        for (var entry : by.entrySet()) {
            switch (entry.getKey()) {
                case "day" -> {
                    var day = LocalDate.parse(entry.getValue());
                    result = result.with("from", day.toString())
                            .with("to", day.plusDays(1).toString());
                }
                case "week" -> {
                    // The period can begin or end inside the week.
                    var monday = LocalDate.parse(entry.getValue());
                    var from = day("from");
                    var to = day("to");
                    result = result.with("from", (monday.isBefore(from) ? from : monday).toString())
                            .with("to", (monday.plusDays(7).isAfter(to) ? to : monday.plusDays(7)).toString());
                }
                case "person" -> {
                    result = result.with("person", entry.getValue());
                    if (!ofActivity()) result = result.with("role", Objects.requireNonNullElse(get("role"), "author"));
                }
                default -> result = result.with(entry.getKey(), entry.getValue());
            }
        }
        return result;
    }

    /**
     * The period of equal length before the asked one. Null without a period, and for the latest recorded change of
     * stored work: a later change moved it, so what changed in an earlier period is not known.
     */
    @Nullable
    WorkItemQuery previous(boolean staged) {
        if (!has("from") || (!ofActivity() && !has("stage") && !staged)) return null;
        var from = day("from");
        return with("from", from.minusDays(days()).toString()).with("to", from.toString());
    }

    /** The one text of this question: keys in order, values percent-encoded. A client passes it on unchanged. */
    String text() {
        return values.entrySet().stream()
                // The address of a tool names the type, and takes no filter for it.
                .filter(entry -> tool == null || !entry.getKey().equals("type"))
                .flatMap(entry -> entry.getValue().stream()
                        .map(value -> entry.getKey() + "="
                                + URLEncoder.encode(value, StandardCharsets.UTF_8)
                                        .replace("+", "%20")))
                .collect(Collectors.joining("&"));
    }
}
