package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Searched;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.context.evidence.WorkTools;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Replay the bounded reads before trusting a receipt. A directory listing cannot substantiate a quote. */
final class EvidenceCoverage {
    private final PinnedRead work;

    interface StoredAnswers {
        WorkTools.Answer get(JsonNode query, String id);
    }

    private final StoredAnswers answers;
    private @Nullable Long connection;
    private final Map<String, SourceOperations.Entry> entries = new HashMap<>();
    private final Map<String, UUID> originals = new HashMap<>();
    private final Map<String, Set<UUID>> inputsByPart = new HashMap<>();
    private final List<Set<UUID>> findings = new ArrayList<>();
    private final Map<JsonNode, String> searches = new HashMap<>();
    private final List<Span> presented = new ArrayList<>();
    private final Map<String, PinnedSources.Entry> cited = new HashMap<>();
    private final Set<Keyed> listed = new HashSet<>();
    private final Set<SourceKind> opened = new HashSet<>();
    private final Set<Keyed> openedParts = new HashSet<>();
    private final Set<JsonNode> continuations = new HashSet<>();
    private final List<JsonNode> receipts = new ArrayList<>();
    private final Map<String, Searched> searched = new HashMap<>();
    private final List<Opened> pages = new ArrayList<>();
    private final Map<String, Set<PersonIdentity>> people = new HashMap<>();

    /** The number of the item. A listing names it with its connection too, as in {@code item:4:<digest>}. */
    private static String itemId(JsonNode value) {
        var name = EvidenceQuery.text(value, "item");
        return name.startsWith("item:") ? name.split(":", 3)[1] : name;
    }

    /**
     * @param partType the type of the part that the page shows
     * @param partKey set when the run opened only that part
     */
    record Opened(
            String item,
            @Nullable Long connection,
            String partType,
            @Nullable String partKey,
            JsonNode page) {}

    List<Opened> pages() {
        return List.copyOf(pages);
    }

    /** The connection that the run read the reviewed item through. Submitted work has none. */
    @Nullable
    Long connection() {
        return connection;
    }

    /** Every receipt that the replay confirmed. */
    List<JsonNode> receipts() {
        return List.copyOf(receipts);
    }

    /** What each receipt with an item looked at. */
    Map<String, Searched> searched() {
        return Map.copyOf(searched);
    }

    /** Who holds each role of the reviewed item, as its own open says. */
    Map<String, Set<PersonIdentity>> people() {
        return Map.copyOf(people);
    }

    Set<Keyed> listed() {
        return Set.copyOf(listed);
    }

    Set<Keyed> openedParts() {
        return Set.copyOf(openedParts);
    }

    JsonNode pin() {
        return work.pin();
    }

    void check(JsonNode coverage) {
        if (!coverage.isArray()) throw EvidenceQuery.invalid();
        for (var step : coverage) checkStep(step);
    }

    Set<SourceKind> opened() {
        return Set.copyOf(opened);
    }

    List<Set<UUID>> findings() {
        return List.copyOf(findings);
    }

    Map<String, PinnedSources.Entry> cited() {
        return Map.copyOf(cited);
    }

    EvidenceCoverage(PinnedRead work, StoredAnswers answers) {
        this.answers = answers;
        this.work = work;
    }

    boolean verifies(JsonNode closure) {
        try {
            var coverage = closure.path("coverage");
            if (!work.pin().equals(closure.path("pin")) || !coverage.isArray() || coverage.isEmpty()) return false;
            for (var step : coverage) checkStep(step);
            String kind = EvidenceQuery.text(closure, "kind");
            if ((kind.equals("check") || kind.equals("checked")) && !openedParts.containsAll(listed)) return false;
            return switch (kind) {
                case "check" -> {
                    var judgment = closure.path("judgment");
                    yield checkClaims(
                                    judgment.path(
                                            judgment.path("outcome").asString().equals("NOT_MET")
                                                    ? "findings"
                                                    : "evidence"),
                                    "NOT_MET".equals(judgment.path("outcome").asString()))
                            && (!judgment.has("example") || quote(judgment.path("example")));
                }
                case "checked" -> checkClaims(closure.path("evidence"), false);
                case "unchecked", "partial" -> true;
                default -> false;
            };
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private void checkStep(JsonNode step) {
        EvidenceQuery.text(step, "step");
        for (var name : List.of("receipts", "read", "presented", "omitted")) {
            if (!step.path(name).isArray()) throw EvidenceQuery.invalid();
        }
        int prior = presented.size();
        var returned = new ArrayList<Span>();
        var omitted = new HashSet<JsonNode>();
        step.path("omitted").forEach(omitted::add);
        for (var receipt : step.path("receipts")) {
            var query = receipt.path("query");
            if (!PartReceipt.accepts(query) || (query.has("cursor") && !continuations.contains(query)))
                throw EvidenceQuery.invalid();
            var answer = answers.get(query, EvidenceQuery.text(receipt, "id"));
            var replay = answer.result();
            if (!receipt.equals(replay.path("receipt"))) throw EvidenceQuery.invalid();
            receipts.add(receipt);
            if (query.path("item").equals(work.pin().path("work"))) connection = answer.connectionId();
            if (query.has("item"))
                searched(query, answer).ifPresent(one -> searched.put(EvidenceQuery.text(receipt, "id"), one));
            if (receipt.has("cursor") && query instanceof ObjectNode request)
                continuations.add(request.deepCopy().put("cursor", EvidenceQuery.text(receipt, "cursor")));
            for (var gap : receipt.path("omitted")) if (!omitted.contains(gap)) throw EvidenceQuery.invalid();
            if (query.path("item").equals(work.pin().path("work")) && query.has("partType"))
                answer.object()
                        .ifPresent(id -> inputsByPart
                                .computeIfAbsent(EvidenceQuery.text(query, "partType"), _ -> new HashSet<>())
                                .add(id));
            for (var page : replay.path("pages")) {
                if (!query.path("op").asString().equals("open")) throw EvidenceQuery.invalid();
                Span span = Span.of(page);
                // An open of the item itself names no part type. Each page names its own.
                pages.add(new Opened(
                        itemId(query),
                        answer.connectionId(),
                        EvidenceQuery.text(page, "partType"),
                        query.path("partKey").asString(null),
                        page));
                answer.object().ifPresent(id -> originals.put(span.source(), id));
                var original = new SourceOperations.Entry(
                        span.source(),
                        span.revision(),
                        EvidenceQuery.text(page, "path"),
                        page.required("text").asString(),
                        null,
                        null,
                        null,
                        List.of(),
                        answer.source(),
                        null,
                        answer.writers());
                var priorEntry = entries.putIfAbsent(span.source(), original);
                if (priorEntry != null && !original.equals(priorEntry)) throw EvidenceQuery.invalid();
                returned.add(span);
            }
            var result = replay.path("result");
            if ("opened".equals(result.path("state").asString(""))) {
                opened.addAll(answer.sources());
                if (query.path("item").equals(work.pin().path("work")) && !query.has("partType"))
                    for (var person : result.path("people"))
                        people.computeIfAbsent(EvidenceQuery.text(person, "role"), _ -> new HashSet<>())
                                .add(identity(person));
            }
            if ("search".equals(query.path("op").asString(""))
                    && "".equals(query.path("text").asString(null))
                    && !query.has("partKey")
                    && query.path("item").equals(work.pin().path("work"))) {
                for (var item : result.path("items")) listed.add(Keyed.of(item));
            }
            if ("opened".equals(result.path("state").asString(""))
                    && result.has("partKey")
                    && !result.has("field")
                    && !result.has("location")
                    && "complete".equals(receipt.path("status").asString(""))) openedParts.add(Keyed.of(result));
            if (!query.has("cursor")
                    && !query.has("partKey")
                    && receipt.path("status").asString().equals("complete")
                    && receipt.path("matches").asInt() == 0
                    && replay.path("result").hasNonNull("completeAt")
                    && query.path("item").equals(work.pin().path("work"))) {
                if (query.path("op").asString().equals("search")
                        && !query.path("text").asString("").isEmpty()
                        && query.path("partType").equals(receipt.path("scope")))
                    searches.put(receipt, EvidenceQuery.text(query, "text"));
                if (query.path("op").asString().equals("follow")
                        && query.path("relation").equals(receipt.path("scope"))
                        && !query.path("incoming").asBoolean(false))
                    searches.put(receipt, EvidenceQuery.text(query, "relation"));
            }
        }
        var inspected = new ArrayList<Span>();
        for (var range : step.path("read")) {
            var span = Span.of(range);
            if (!span.in(returned)) throw EvidenceQuery.invalid();
            inspected.add(span);
        }
        for (var range : step.path("presented")) {
            var span = Span.of(range);
            if (!span.in(inspected)) throw EvidenceQuery.invalid();
            presented.add(span);
        }
        if (step.has("observations")) {
            var observations = step.path("observations");
            if (!observations.isArray()) throw EvidenceQuery.invalid();
            for (var observation : observations) {
                if (!EvidenceQuery.text(observation, "kind").equals("observed")) throw EvidenceQuery.invalid();
                var quotes = observation.path("quotes");
                if (!quotes.isArray() || quotes.isEmpty()) throw EvidenceQuery.invalid();
                for (var quote : quotes) {
                    if (!Span.of(quote).in(presented.subList(prior, presented.size())) || !quote(quote))
                        throw EvidenceQuery.invalid();
                }
            }
        }
    }

    static PersonIdentity identity(JsonNode person) {
        return new PersonIdentity(
                Long.parseLong(EvidenceQuery.text(person, "serverId")),
                EvidenceQuery.text(person, "subject"),
                person.has("teamId") ? EvidenceQuery.text(person, "teamId") : null);
    }

    /** The version of a linked item is the one at which its answer is whole. */
    private Optional<Searched> searched(JsonNode query, WorkTools.Answer answer) {
        var item = itemId(query);
        var result = answer.result().path("result");
        var version = item.equals(work.pin().path("work").asString(null))
                ? work.pin().path("revision")
                : result.hasNonNull("completeAt") ? result.path("completeAt") : result.path("version");
        return version.isString()
                ? Optional.of(new Searched(Long.parseLong(item), answer.connectionId(), version.asString()))
                : Optional.empty();
    }

    private boolean checkClaims(JsonNode claims, boolean closureIsProblem) {
        if (!claims.isArray() || claims.isEmpty()) return false;
        for (var claim : claims) {
            var inputs = new HashSet<UUID>();
            switch (EvidenceQuery.text(claim, "kind")) {
                case "missing" -> {
                    var search = claim.path("search");
                    inputs.addAll(inputsByPart.getOrDefault(
                            search.at("/query/partType").asString(""), Set.of()));
                    if (!claim.path("scope").equals(search.path("scope"))
                            || !EvidenceQuery.text(claim, "expected").equals(searches.get(search))) return false;
                }
                case "observed" -> {}
                default -> {
                    return false;
                }
            }
            var quotes = claim.path("quotes");
            if (!quotes.isArray()
                    || (quotes.isEmpty() && !(claim.path("kind").asString("").equals("missing") && closureIsProblem)))
                return false;
            for (var quote : quotes) {
                if (!quote(quote)) return false;
                if (closureIsProblem) {
                    var object = originals.get(EvidenceQuery.text(quote, "source"));
                    if (object == null) return false;
                    inputs.add(object);
                }
            }
            if (closureIsProblem) findings.add(Set.copyOf(inputs));
        }
        return true;
    }

    boolean quote(JsonNode node) {
        var span = Span.of(node);
        var entry = entries.get(span.source());
        if (entry == null || !entry.revision().equals(span.revision()) || !span.in(presented)) return false;
        if (!node.path("quote").isString()) return false;
        var source = PinnedSources.Entry.of(entry);
        source.original(span.from(), span.to(), node.path("quote").asString());
        cited.put(entry.source(), source);
        return true;
    }

    /** One part with a key, at the version that was listed or opened. */
    record Keyed(String item, String partType, String partKey, String version) {
        static Keyed of(JsonNode value) {
            return new Keyed(
                    itemId(value),
                    EvidenceQuery.text(value, "partType"),
                    EvidenceQuery.text(value, "partKey"),
                    EvidenceQuery.text(value, "version"));
        }
    }

    private record Span(String source, String revision, int from, int to) {
        static Span of(JsonNode value) {
            int from = EvidenceQuery.line(value, "from");
            int to = EvidenceQuery.line(value, "to");
            if (to < from) throw EvidenceQuery.invalid();
            return new Span(EvidenceQuery.text(value, "source"), EvidenceQuery.text(value, "revision"), from, to);
        }

        boolean in(List<Span> ranges) {
            return ranges.stream()
                    .anyMatch(span -> source.equals(span.source())
                            && revision.equals(span.revision())
                            && from >= span.from()
                            && to <= span.to());
        }
    }
}
