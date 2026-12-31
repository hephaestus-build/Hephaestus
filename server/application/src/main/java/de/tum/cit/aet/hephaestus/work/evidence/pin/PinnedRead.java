package de.tum.cit.aet.hephaestus.work.evidence.pin;

import com.github.benmanes.caffeine.cache.Cache;
import de.tum.cit.aet.hephaestus.platform.security.HiddenCharacters;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** A read and its replay use only this version. The binding includes a nonce kept inside the object. */
record PinnedRead(
        JsonNode pin,
        String binding,
        SourceOperations.Snapshot snapshot,
        long workspaceId,
        Function<SourceOperations.Tree, SourceOperations.Files> trees,
        @Nullable Cache<Asked, JsonNode> repositoryReads) {
    /** A question to a repository. The answer belongs to one workspace, and the binding to one reader of one version. */
    record Asked(long workspaceId, String binding, JsonNode query) {}

    PinnedRead(JsonNode pin, String binding, SourceOperations.Snapshot snapshot) {
        this(
                pin,
                binding,
                snapshot,
                0,
                _ -> {
                    throw new SecurityException();
                },
                null);
    }

    private static final int PAGE_COUNT = 64;
    private static final int MAX_CHARS = Passage.MAX_CHARS;

    JsonNode read(JsonNode query) {
        var request = EvidenceQuery.parse(query, binding);
        var section = snapshot.sections().stream()
                .filter(s -> s.scope().equals(request.scope()))
                .findFirst()
                .orElse(new SourceOperations.Section(request.scope(), "unsupported", List.of(), List.of()));
        var tree = section.tree();
        if (tree != null
                && RepositoryRead.answers(request)
                // The names of another commit say nothing about this one.
                && (!request.op().equals("references")
                        || List.of(tree.revision(), snapshot.revision())
                                .contains(query.path("index").asString()))) {
            var asked = new Asked(workspaceId, binding, query);
            var known = repositoryReads == null ? null : repositoryReads.getIfPresent(asked);
            if (known != null) return known;
            var answer = repository(section, tree).read(pin, query, request);
            if (repositoryReads != null) repositoryReads.put(asked, answer);
            return answer;
        }
        var entries = section.entries();
        var result = JsonNodeFactory.instance.objectNode();
        var receipt = result.putObject("receipt");
        var pages = result.putArray("pages");
        String id = request.receipt();
        receipt.put("id", id);
        receipt.set("pin", pin);
        receipt.put("scope", request.scope());
        receipt.set("query", query);
        String status = section.status();
        if (EvidenceQuery.referenceSearch(query)
                && status.equals("complete")
                && entries.stream()
                                .filter(e -> e.path().equals("item/record.json"))
                                .count()
                        != 1) status = "unavailable";
        if (request.incomplete() && status.equals("complete")) status = "partial";
        if (Set.of("complete", "partial").contains(status)) {
            if (request.op().equals("references")
                    && (entries.isEmpty()
                            || !snapshot.revision().equals(query.path("index").asString())
                            || entries.stream()
                                    .anyMatch(e -> !snapshot.revision().equals(e.index())))) status = "unsupported";
            if (request.op().equals("diff")
                    && entries.stream()
                            .noneMatch(e ->
                                    Objects.equals(e.base(), query.path("base").asString()))) status = "unavailable";
        }
        int start = request.start();
        int scanned = 0;
        int chars = 0;
        var skipped = new ArrayList<String>();
        int matches = 0;
        boolean readable = status.equals("complete") || status.equals("partial");
        if (readable) {
            if (start > 0 && start >= entries.size()) throw EvidenceQuery.invalid();
            read:
            for (int i = start; i < entries.size(); i++) {
                var entry = entries.get(i);
                boolean accepted = request.accepts().test(entry);
                if (accepted && request.regex()) {
                    var found = EvidenceQuery.matches(Objects.requireNonNull(request.pattern()), entry.text());
                    if (found == null) {
                        status = "partial";
                        skipped.add(entry.path() + ": the pattern needs too many steps");
                    }
                    accepted = found != null && !found.isEmpty();
                }
                if (accepted) {
                    String content = request.op().equals("list") ? entry.path() : entry.text();
                    int from = 1;
                    if (request.op().equals("range")) {
                        from = EvidenceQuery.line(query, "from");
                        content = PinnedSources.lines(content, from, EvidenceQuery.line(query, "to"));
                    }
                    var passages = Passage.of(content, from);
                    int first = i == start ? request.part() : 0;
                    if (first >= passages.size()) throw EvidenceQuery.invalid();
                    for (int p = first; p < passages.size(); p++) {
                        var passage = passages.get(p);
                        String plain = HiddenCharacters.mark(passage.text());
                        if (!pages.isEmpty() && (pages.size() >= PAGE_COUNT || chars + plain.length() > MAX_CHARS)) {
                            // A page break can be resolved by reading on. A skipped match remains a gap.
                            receipt.put("cursor", EvidenceQuery.cursor(request.key(), i, p, status.equals("partial")));
                            status = "partial";
                            break read;
                        }
                        if (p == first) matches++;
                        chars += plain.length();
                        var page = pages.addObject();
                        page.put("id", id + "." + i + (p == 0 ? "" : "." + p))
                                .put("path", entry.path())
                                .put("source", entry.source())
                                .put("revision", entry.revision())
                                .put("text", passage.text())
                                .put("plain", plain)
                                .put("receipt", id)
                                .put("from", passage.from())
                                .put("to", passage.to());
                        if (entry.author() != null) page.put("author", entry.author());
                    }
                }
                scanned++;
            }
            if (request.op().equals("range") && matches != 1) throw EvidenceQuery.invalid();
        }
        receipt.put("scanned", scanned).put("matches", matches).put("status", status);
        if (section.status().equals("complete") && readable) receipt.put("total", entries.size());
        else receipt.putNull("total");
        var omitted = receipt.putArray("omitted");
        if (!status.equals("complete")) {
            String reason = switch (status) {
                case "partial" -> "INCOMPLETE";
                case "withheld" -> "WITHHELD";
                case "unsupported" -> "UNSUPPORTED";
                default -> "UNAVAILABLE";
            };
            name(omitted, section.omissions(), reason);
            name(omitted, skipped, "RESOURCE_LIMIT");
            if (omitted.isEmpty()) omitted.addObject().put("reason", reason);
        }
        return result;
    }

    static void name(ArrayNode omitted, List<String> gaps, String reason) {
        for (var gap : gaps)
            omitted.addObject()
                    .put("source", gap.substring(0, Math.min(1024, gap.length())))
                    .put("reason", reason);
    }

    private RepositoryRead repository(SourceOperations.Section section, SourceOperations.Tree tree) {
        return new RepositoryRead(section, tree, snapshot.receipt(), trees.apply(tree));
    }

    /** The original behind a page of the pinned tree, found again by its path. */
    Optional<SourceOperations.Entry> original(String scope, String path, String source) {
        return snapshot.sections().stream()
                .filter(section -> section.scope().equals(scope))
                .findFirst()
                .flatMap(section -> {
                    var tree = section.tree();
                    return tree == null
                            ? Optional.empty()
                            : repository(section, tree).entry(path, source);
                });
    }

    boolean verifies(JsonNode closure) {
        return new EvidenceCoverage(this).verifies(closure);
    }
}
