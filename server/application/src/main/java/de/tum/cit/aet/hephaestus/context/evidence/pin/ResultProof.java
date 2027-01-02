package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Address;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Maker;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Place;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Spot;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.VerifiedResult;
import de.tum.cit.aet.hephaestus.context.evidence.pin.EvidenceCoverage.Opened;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Proves the result of a run with its own reads: what it speaks about exists, and what it quotes was shown. */
record ResultProof(EvidenceCoverage coverage) {
    private static final String COMPLETE = "complete";

    Optional<VerifiedResult> of(JsonNode result) {
        try {
            if (!coverage.pin().equals(result.path("pin"))) return Optional.empty();
            coverage.check(result.path("coverage"));
            var listed = listed();
            var all = listed.values().stream().flatMap(Set::stream).collect(Collectors.toSet());
            var known = coverage.listed().stream()
                    .map(one -> new Place(one.partType(), one.partKey(), one.version()))
                    .collect(Collectors.toSet());
            for (var check : result.path("checks")) {
                if (!exists(check.path("subject"), known)
                        || !quotes(check)
                        || (check.has("requirement") && !coverage.quote(check.path("requirement")))
                        || !searched(check)) return Optional.empty();
            }
            for (var finding : result.path("findings")) {
                if (!exists(finding.path("subject"), known) || !quotes(finding) || !searched(finding))
                    return Optional.empty();
            }
            for (var scope : result.path("scopes")) {
                for (var left : scope.path("notChecked"))
                    if (left.has("subject") && !exists(left.path("subject"), known)) return Optional.empty();
            }
            return Optional.of(new VerifiedResult(
                    coverage.connection(),
                    coverage.cited(),
                    addresses(known),
                    coverage.searched(),
                    makers(known),
                    coverage.people(),
                    listed,
                    read(listed, all),
                    digests(known)));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    private boolean exists(JsonNode subject, Set<Place> known) {
        if (!subject.has("partType") && !subject.has("partKey"))
            return coverage.pin().path("revision").equals(subject.path("version"));
        return known.contains(new Place(
                EvidenceQuery.text(subject, "partType"),
                EvidenceQuery.text(subject, "partKey"),
                EvidenceQuery.text(subject, "version")));
    }

    private boolean quotes(JsonNode claim) {
        for (var quote : claim.path("quotes")) if (!coverage.quote(quote)) return false;
        return true;
    }

    /** A search proves something only when the run read it to its end, and a search for words only when it found none. */
    private boolean searched(JsonNode claim) {
        var receipts = coverage.receipts();
        for (var receipt : claim.path("searched"))
            if (!receipts.contains(receipt) || !status(receipt) || foundWords(receipt)) return false;
        return true;
    }

    private static boolean foundWords(JsonNode receipt) {
        var query = receipt.path("query");
        return "search".equals(query.path("op").asString(""))
                && !query.path("text").asString("").isEmpty()
                && receipt.path("matches").asInt() > 0;
    }

    private static boolean status(JsonNode receipt) {
        return COMPLETE.equals(receipt.path("status").asString(""));
    }

    private boolean ofItem(JsonNode query) {
        return coverage.pin().path("work").equals(query.path("item")) && !query.has("partKey");
    }

    private Map<String, Set<Place>> listed() {
        var parts = new HashMap<String, Set<Place>>();
        for (var receipt : coverage.receipts()) {
            var query = receipt.path("query");
            if (status(receipt)
                    && ofItem(query)
                    && "search".equals(query.path("op").asString(""))
                    && "".equals(query.path("text").asString(null)))
                parts.put(EvidenceQuery.text(query, "partType"), new HashSet<>());
        }
        for (var one : coverage.listed()) {
            var places = parts.get(one.partType());
            if (places != null) places.add(new Place(one.partType(), one.partKey(), one.version()));
        }
        return parts;
    }

    /** A listing alone reads nothing, so its part type counts only when each part was opened too. */
    private Set<String> read(Map<String, Set<Place>> listed, Set<Place> all) {
        var read = new HashSet<String>();
        for (var receipt : coverage.receipts()) {
            var query = receipt.path("query");
            if (!status(receipt) || !ofItem(query)) continue;
            switch (query.path("op").asString("")) {
                // An open of the item itself names no part type.
                case "open" -> {
                    if (query.has("partType")) read.add(EvidenceQuery.text(query, "partType"));
                }
                case "follow" -> {
                    if (!query.path("incoming").asBoolean(false)) read.add(EvidenceQuery.text(query, "relation"));
                }
                default -> {}
            }
        }
        var opened = coverage.openedParts().stream()
                .map(one -> new Place(one.partType(), one.partKey(), one.version()))
                .filter(all::contains)
                .collect(Collectors.toSet());
        listed.forEach((part, places) -> {
            if (opened.containsAll(places)) read.add(part);
        });
        return read;
    }

    private boolean root(Opened opened) {
        return opened.item().equals(coverage.pin().path("work").asString(null));
    }

    /** The place of a page of the reviewed item. Each page names the key of its part. */
    private Optional<Place> place(Opened opened, Set<Place> known) {
        if (!root(opened)) return Optional.empty();
        String key = EvidenceQuery.text(opened.page(), "partKey");
        return known.stream()
                .filter(place ->
                        place.part().equals(opened.partType()) && place.member().equals(key))
                .findFirst();
    }

    private Map<String, Address> addresses(Set<Place> known) {
        var addresses = new HashMap<String, Address>();
        for (var opened : coverage.pages()) {
            var page = opened.page();
            addresses.putIfAbsent(
                    EvidenceQuery.text(page, "source"),
                    new Address(
                            Long.parseLong(opened.item()),
                            opened.connection(),
                            EvidenceQuery.text(root(opened) ? coverage.pin() : page, "revision"),
                            opened.partType(),
                            member(opened, known)));
        }
        return addresses;
    }

    private @Nullable String member(Opened opened, Set<Place> known) {
        return place(opened, known).map(Place::member).orElse(opened.partKey());
    }

    /**
     * The same text has the same digest, whether the run opened the place by itself or as a piece of its part. A
     * place that was not read to its end has none.
     */
    private Map<Spot, String> digests(Set<Place> known) {
        var texts = new HashMap<Spot, StringBuilder>();
        var paths = new HashMap<Spot, String>();
        var seen = new HashSet<String>();
        for (var opened : coverage.pages()) {
            var spot = new Spot(Long.parseLong(opened.item()), opened.partType(), member(opened, known));
            if (opened.partKey() == null ? alone(spot) || !whole(spot) : !alone(spot)) continue;
            if (!seen.add(EvidenceQuery.text(opened.page(), "source"))) continue;
            var path = EvidenceQuery.text(opened.page(), "path");
            var text = texts.computeIfAbsent(spot, _ -> new StringBuilder());
            // A long section goes on with the next page, so its place stands only where it starts.
            if (!path.equals(paths.put(spot, path)))
                text.append('\0').append(path).append('\0');
            text.append(opened.page().required("text").asString());
        }
        return texts.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        one -> CanonicalDigest.sha256Hex(one.getValue().toString())));
    }

    /** The run opened this part by itself, to its end. */
    private boolean alone(Spot spot) {
        var item = Long.toString(spot.item());
        return coverage.openedParts().stream()
                .anyMatch(one -> one.item().equals(item)
                        && one.partType().equals(spot.part())
                        && one.partKey().equals(spot.member()));
    }

    /** The run opened all parts of the type to their end. */
    private boolean whole(Spot spot) {
        return coverage.receipts().stream()
                .filter(ResultProof::status)
                .map(receipt -> receipt.path("query"))
                .anyMatch(query -> "open".equals(query.path("op").asString(""))
                        && !query.has("partKey")
                        && Long.toString(spot.item()).equals(query.path("item").asString(""))
                        && spot.part().equals(query.path("partType").asString("")));
    }

    /** The writer of each place. The first page of a part names it. */
    private Map<Place, Maker> makers(Set<Place> known) {
        var makers = new HashMap<Place, Maker>();
        for (var opened : coverage.pages()) {
            var writer = opened.page().path("writer");
            if (writer.isObject()) place(opened, known).ifPresent(place -> makers.putIfAbsent(place, maker(writer)));
        }
        return makers;
    }

    private static Maker maker(JsonNode writer) {
        return new Maker(EvidenceCoverage.identity(writer), Instant.parse(EvidenceQuery.text(writer, "time")));
    }
}
