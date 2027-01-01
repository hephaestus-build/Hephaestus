package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Address;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Maker;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Place;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Spot;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.VerifiedResult;
import de.tum.cit.aet.hephaestus.context.evidence.pin.EvidenceCoverage.Opened;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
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
                    .map(one -> new Place(one.part(), one.member(), one.version()))
                    .collect(Collectors.toSet());
            for (var check : result.path("checks")) {
                if (!exists(check.path("subject"), known) || !quotes(check) || !searched(check))
                    return Optional.empty();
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
                    coverage.cited(), addresses(known), makers(known), listed, read(listed, all), digests(known)));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    private boolean exists(JsonNode subject, Set<Place> known) {
        if (!subject.has("part") && !subject.has("partKey"))
            return coverage.pin().path("revision").equals(subject.path("version"));
        return known.contains(new Place(
                EvidenceQuery.text(subject, "part"),
                EvidenceQuery.text(subject, "partKey"),
                EvidenceQuery.text(subject, "version")));
    }

    private boolean quotes(JsonNode claim) {
        for (var quote : claim.path("quotes")) if (!coverage.quote(quote)) return false;
        return true;
    }

    /** A search proves something only when the run read it to its end. */
    private boolean searched(JsonNode claim) {
        var receipts = coverage.receipts();
        for (var receipt : claim.path("searched")) if (!receipts.contains(receipt) || !status(receipt)) return false;
        return true;
    }

    private static boolean status(JsonNode receipt) {
        return COMPLETE.equals(receipt.path("status").asString(""));
    }

    private boolean ofItem(JsonNode query) {
        return coverage.pin().path("work").equals(query.path("item")) && !query.has("member");
    }

    private Map<String, Set<Place>> listed() {
        var parts = new HashMap<String, Set<Place>>();
        for (var receipt : coverage.receipts()) {
            var query = receipt.path("query");
            if (status(receipt)
                    && ofItem(query)
                    && "search".equals(query.path("op").asString(""))
                    && "".equals(query.path("text").asString(null)))
                parts.put(EvidenceQuery.text(query, "part"), new HashSet<>());
        }
        for (var one : coverage.listed()) {
            var places = parts.get(one.part());
            if (places != null) places.add(new Place(one.part(), one.member(), one.version()));
        }
        return parts;
    }

    /** A listing alone reads nothing, so its part counts only when each member was opened too. */
    private Set<String> read(Map<String, Set<Place>> listed, Set<Place> all) {
        var read = new HashSet<String>();
        for (var receipt : coverage.receipts()) {
            var query = receipt.path("query");
            if (!status(receipt) || !ofItem(query)) continue;
            switch (query.path("op").asString("")) {
                case "open" -> read.add(EvidenceQuery.text(query, "part"));
                case "follow" -> {
                    if (!query.path("incoming").asBoolean(false)) read.add(EvidenceQuery.text(query, "relation"));
                }
                default -> {}
            }
        }
        var opened = coverage.openedMembers().stream()
                .map(one -> new Place(one.part(), one.member(), one.version()))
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

    /** The place of a page of the reviewed item. A whole part names the member before the place of each page. */
    private Optional<Place> place(Opened opened, Set<Place> known) {
        if (!root(opened)) return Optional.empty();
        String path = EvidenceQuery.text(opened.page(), "path");
        return known.stream()
                .filter(place -> place.part().equals(opened.part())
                        && (opened.member() == null
                                ? path.startsWith(place.member() + ":")
                                : opened.member().equals(place.member())))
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
                            EvidenceQuery.text(root(opened) ? coverage.pin() : page, "revision"),
                            opened.part(),
                            member(opened, known)));
        }
        return addresses;
    }

    private @Nullable String member(Opened opened, Set<Place> known) {
        return place(opened, known).map(Place::member).orElse(opened.member());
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
            var spot = new Spot(Long.parseLong(opened.item()), opened.part(), member(opened, known));
            if (opened.member() == null ? alone(spot) || !whole(spot) : !alone(spot)) continue;
            if (!seen.add(EvidenceQuery.text(opened.page(), "source"))) continue;
            var path = EvidenceQuery.text(opened.page(), "path");
            var prefix = spot.member() + ":";
            path = path.startsWith(prefix) ? path.substring(prefix.length()) : path;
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

    /** The run opened this member by itself, to its end. */
    private boolean alone(Spot spot) {
        var item = Long.toString(spot.item());
        return coverage.openedMembers().stream()
                .anyMatch(one -> one.item().equals(item)
                        && one.part().equals(spot.part())
                        && one.member().equals(spot.member()));
    }

    /** The run opened the whole part to its end. */
    private boolean whole(Spot spot) {
        return coverage.receipts().stream()
                .filter(ResultProof::status)
                .map(receipt -> receipt.path("query"))
                .anyMatch(query -> "open".equals(query.path("op").asString(""))
                        && !query.has("member")
                        && Long.toString(spot.item()).equals(query.path("item").asString(""))
                        && spot.part().equals(query.path("part").asString("")));
    }

    /** The first byline on the pages of a place. */
    private Map<Place, Maker> makers(Set<Place> known) {
        var makers = new HashMap<Place, Maker>();
        for (var opened : coverage.pages()) {
            var byline = opened.page().path("byline");
            if (byline.isObject()) place(opened, known).ifPresent(place -> makers.putIfAbsent(place, maker(byline)));
        }
        return makers;
    }

    private static Maker maker(JsonNode byline) {
        return new Maker(
                new PersonIdentity(
                        Long.parseLong(EvidenceQuery.text(byline, "serverId")),
                        EvidenceQuery.text(byline, "subject"),
                        byline.has("teamId") ? EvidenceQuery.text(byline, "teamId") : null),
                Instant.parse(EvidenceQuery.text(byline, "time")));
    }
}
