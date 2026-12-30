package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.HiddenCharacters;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** A read and its replay use only this version. The binding includes a nonce kept inside the object. */
record PinnedRead(JsonNode pin, String binding, SourceOperations.Snapshot snapshot) {
    private static final int PAGE_COUNT = 64;
    private static final int MAX_CHARS = 128 * 1024;

    JsonNode read(JsonNode query) {
        var request = EvidenceQuery.parse(query, binding);
        var section = snapshot.sections().stream()
                .filter(s -> s.scope().equals(request.scope()))
                .findFirst()
                .orElse(new SourceOperations.Section(request.scope(), "unsupported", List.of(), List.of()));
        var entries = section.entries();
        var result = JsonNodeFactory.instance.objectNode();
        var receipt = result.putObject("receipt");
        var pages = result.putArray("pages");
        String id = new CanonicalDigest()
                .add("receipt")
                .add(request.key())
                .addInt(request.start())
                .hex();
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
        int matches = 0;
        boolean readable = status.equals("complete") || status.equals("partial");
        if (readable) {
            if (start > 0 && start >= entries.size()) throw EvidenceQuery.invalid();
            for (int i = start; i < entries.size(); i++) {
                var entry = entries.get(i);
                if (request.accepts().test(entry)) {
                    String content = request.op().equals("list") ? entry.path() : entry.text();
                    int from = 1;
                    if (request.op().equals("range")) {
                        from = EvidenceQuery.line(query, "from");
                        content = PinnedSources.lines(content, from, EvidenceQuery.line(query, "to"));
                    }
                    if (content.length() > MAX_CHARS) {
                        status = "partial";
                        matches++;
                        scanned++;
                        continue;
                    }
                    String plain = HiddenCharacters.mark(content);
                    if (plain.length() > MAX_CHARS) {
                        status = "partial";
                        matches++;
                        scanned++;
                        continue;
                    }
                    if (pages.size() >= PAGE_COUNT || chars + plain.length() > MAX_CHARS) {
                        // A page break can be resolved by reading on. A skipped match remains a gap.
                        receipt.put("cursor", EvidenceQuery.cursor(request.key(), i, status.equals("partial")));
                        status = "partial";
                        break;
                    }
                    matches++;
                    chars += plain.length();
                    var page = pages.addObject();
                    page.put("id", id + "." + i)
                            .put("path", entry.path())
                            .put("source", entry.source())
                            .put("revision", entry.revision())
                            .put("text", content)
                            .put("plain", plain)
                            .put("receipt", id)
                            .put("from", from)
                            .put(
                                    "to",
                                    from
                                            + (int) content.chars()
                                                    .filter(c -> c == '\n')
                                                    .count());
                    if (entry.author() != null) page.put("author", entry.author());
                }
                scanned++;
            }
            if (request.op().equals("range") && matches != 1) throw EvidenceQuery.invalid();
        }
        receipt.put("scanned", scanned).put("matches", matches).put("status", status);
        if (section.status().equals("complete") && readable) receipt.put("total", entries.size());
        else receipt.putNull("total");
        var omitted = receipt.putArray("omitted");
        if (!status.equals("complete"))
            omitted.addObject()
                    .put(
                            "reason",
                            switch (status) {
                                case "partial" -> "INCOMPLETE";
                                case "withheld" -> "WITHHELD";
                                case "unsupported" -> "UNSUPPORTED";
                                default -> "UNAVAILABLE";
                            });
        return result;
    }

    boolean verifies(JsonNode closure) {
        return new EvidenceCoverage(this).verifies(closure);
    }
}
