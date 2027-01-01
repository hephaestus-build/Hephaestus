package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.evidence.WorkTools;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Replay the bounded reads before trusting a receipt. A directory listing cannot substantiate a quote. */
final class EvidenceCoverage {
    private final PinnedRead work;
    private final Function<JsonNode, WorkTools.Answer> replayRead;
    private final Map<String, SourceOperations.Entry> entries = new HashMap<>();
    private final Map<String, String> located = new HashMap<>();
    private final Map<JsonNode, String> searches = new HashMap<>();
    private final List<Span> presented = new ArrayList<>();
    private final Map<String, PinnedSources.Entry> cited = new HashMap<>();
    private final Set<JsonNode> continuations = new HashSet<>();

    Map<String, PinnedSources.Entry> cited() {
        return Map.copyOf(cited);
    }

    EvidenceCoverage(PinnedRead work) {
        this(work, query -> new WorkTools.Answer(work.read(query), List.of()));
    }

    EvidenceCoverage(PinnedRead work, Function<JsonNode, WorkTools.Answer> replayRead) {
        this.replayRead = replayRead;
        this.work = work;
        for (var section : work.snapshot().sections()) {
            for (var entry : section.entries()) {
                if (entries.put(entry.source(), entry) != null) throw EvidenceQuery.invalid();
            }
        }
    }

    boolean verifies(JsonNode closure) {
        try {
            var coverage = closure.path("coverage");
            if (!work.pin().equals(closure.path("pin")) || !coverage.isArray() || coverage.isEmpty()) return false;
            for (var step : coverage) checkStep(step);
            return switch (EvidenceQuery.text(closure, "kind")) {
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
        var citable = new ArrayList<Span>();
        var omitted = new HashSet<JsonNode>();
        step.path("omitted").forEach(omitted::add);
        for (var receipt : step.path("receipts")) {
            var query = receipt.path("query");
            if (query.has("cursor") && !continuations.contains(query)) throw EvidenceQuery.invalid();
            var answer = replayRead.apply(query);
            var replay = answer.result();
            if (!receipt.equals(replay.path("receipt"))) throw EvidenceQuery.invalid();
            if (receipt.has("cursor") && query instanceof ObjectNode request)
                continuations.add(request.deepCopy().put("cursor", EvidenceQuery.text(receipt, "cursor")));
            for (var gap : receipt.path("omitted")) if (!omitted.contains(gap)) throw EvidenceQuery.invalid();
            boolean list = query.path("op").asString().equals("list");
            for (var page : replay.path("pages")) {
                Span span = Span.of(page);
                if (PartReceipt.accepts(query)) {
                    var original = new SourceOperations.Entry(
                            span.source(),
                            span.revision(),
                            EvidenceQuery.text(page, "path"),
                            page.required("text").asString(),
                            null,
                            null,
                            null,
                            List.of(),
                            new SourceKind("work.part"),
                            null,
                            answer.writers());
                    var priorEntry = entries.putIfAbsent(span.source(), original);
                    if (priorEntry != null && !original.equals(priorEntry)) throw EvidenceQuery.invalid();
                }
                if (!entries.containsKey(span.source())
                        && receipt.path("scope").asString("").equals("repository"))
                    located.put(span.source(), EvidenceQuery.text(page, "path"));
                returned.add(span);
                if (!list) citable.add(span);
            }
            if (!query.has("cursor")
                    && !query.has("glob")
                    && receipt.path("status").asString().equals("complete")
                    && receipt.path("matches").asInt() == 0) {
                if (PartReceipt.accepts(query)) {
                    if (!replay.path("result").hasNonNull("completeAt")
                            || query.has("member")
                            || !query.path("item").equals(work.pin().path("work"))
                            || !query.path("part").equals(receipt.path("scope"))) continue;
                    if (query.path("op").asString().equals("search"))
                        searches.put(receipt, EvidenceQuery.text(query, "text"));
                    if (query.path("op").asString().equals("follow")
                            && query.path("part").asString().equals("record")
                            && query.path("relation").asString().equals("issues")
                            && !query.path("incoming").asBoolean(false)) searches.put(receipt, "issue reference");
                } else if (query.path("op").asString().equals("search")
                        && (query.path("mode").asString().equals("literal") || EvidenceQuery.referenceSearch(query))) {
                    searches.put(receipt, EvidenceQuery.text(query, "pattern"));
                }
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
            if (span.in(citable)) presented.add(span);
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

    private boolean checkClaims(JsonNode claims, boolean closureIsProblem) {
        if (!claims.isArray() || claims.isEmpty()) return false;
        for (var claim : claims) {
            switch (EvidenceQuery.text(claim, "kind")) {
                case "missing" -> {
                    var search = claim.path("search");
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
            for (var quote : quotes) if (!quote(quote)) return false;
        }
        return true;
    }

    private boolean quote(JsonNode node) {
        var span = Span.of(node);
        var path = located.get(span.source());
        var entry = path == null
                ? entries.get(span.source())
                : entries.computeIfAbsent(
                        span.source(),
                        source -> work.original("repository", path, source).orElse(null));
        if (entry == null || !entry.revision().equals(span.revision()) || !span.in(presented)) return false;
        if (!node.path("quote").isString()) return false;
        var source = PinnedSources.Entry.of(entry);
        source.original(span.from(), span.to(), node.path("quote").asString());
        cited.put(entry.source(), source);
        return true;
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
