package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Part;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Messages;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Posted;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.springframework.modulith.NamedInterface;

/**
 * The parts of one type of one item in reading order, as an integration read them. It answers open and search the
 * same way for each integration.
 *
 * @param writers for a key, people who wrote in the part besides its writer
 * @param fields what the provider says about all parts of the type together, such as the state of all jobs. Only
 *     the answer for the type has them
 * @param gap why the list is not complete
 * @param missing what the list can lack, in words for its reader. Only a list with a gap has it
 */
@NamedInterface(name = "integrations", propagate = false)
public record PartList(
        List<Part> parts,
        Map<String, Set<PersonIdentity>> writers,
        Map<String, String> fields,
        Optional<Gap> gap,
        Optional<String> missing) {
    public PartList(List<Part> parts, Optional<Gap> gap) {
        this(parts, Map.of(), Map.of(), gap, Optional.empty());
    }

    public PartList(List<Part> parts, Map<String, Set<PersonIdentity>> writers, Optional<Gap> gap) {
        this(parts, writers, Map.of(), gap, Optional.empty());
    }

    public PartList {
        parts = List.copyOf(parts);
        writers = Map.copyOf(writers);
        fields = Map.copyOf(fields);
        if (missing.isPresent() && (gap.isEmpty() || missing.get().isBlank()))
            throw new IllegalArgumentException("Only a list with a gap says what it can lack");
    }

    public PartList with(Map<String, String> together) {
        return new PartList(parts, writers, together, gap, missing);
    }

    /** A list that is not complete, with what it can lack. */
    public static PartList lacking(List<Part> parts, String missing) {
        return new PartList(parts, Map.of(), Map.of(), Optional.of(Gap.INCOMPLETE), Optional.of(missing));
    }

    /**
     * Gives each part a version of its own: a digest of all that a reader sees of it. Use it for a part that changes
     * on its own and has no version from the provider.
     */
    public PartList digested(Address item) {
        return new PartList(
                parts.stream().map(part -> part.at(digest(item, part))).toList(), writers, fields, gap, missing);
    }

    private static String digest(Address item, Part part) {
        var digest = new CanonicalDigest()
                .add(item.kind())
                .add(item.item())
                .add(part.partType().wire())
                .add(part.partKey())
                .add(part.format().name())
                .add(part.content());
        new TreeMap<>(part.fields()).forEach((name, value) -> digest.add(name).add(value));
        var by = part.by();
        if (by != null)
            digest.add(Long.toString(by.writer().serverId()))
                    .addNullable(by.writer().teamId())
                    .add(by.writer().subject())
                    .addNullable(by.time() == null ? null : by.time().toString());
        var parent = part.parent();
        digest.addNullable(parent == null ? null : parent.partType().wire() + ":" + parent.partKey());
        var about = part.about();
        if (about != null) {
            digest.add(about.part().partType().wire()).add(about.part().partKey());
            digest.addNullable(about.version().orElse(null));
            var location = about.location().orElse(null);
            if (location != null) location(digest, location);
        }
        var now = part.aboutNow();
        if (now != null) {
            digest.add("now").add(now.part().partType().wire()).add(now.part().partKey());
            digest.addNullable(now.version().orElse(null));
            now.location().ifPresent(location -> location(digest, location));
        }
        return digest.hex();
    }

    private static void location(CanonicalDigest digest, Location location) {
        for (var value : new Object[] {
            location.side(),
            location.startLine(),
            location.endLine(),
            location.quote(),
            location.quoteBefore(),
            location.quoteAfter(),
            location.x(),
            location.y(),
            location.width(),
            location.height(),
            location.row(),
            location.column()
        }) digest.addNullable(value == null ? null : value.toString());
    }

    private List<Part> selected(Address address) {
        return address.partKey()
                .map(key -> parts.stream()
                        .filter(part -> part.partKey().equals(key))
                        .toList())
                .orElse(parts);
    }

    /** The version of an answer with parts that each have their own. One part answers with its version. */
    private String version(Address address, List<Part> selected) {
        if (address.partKey().isPresent() && selected.size() == 1)
            return selected.getFirst().version();
        var digest = new CanonicalDigest()
                .add(address.kind())
                .add(address.item())
                .add(address.partType().orElseThrow().wire());
        for (var part : selected) digest.add(part.partKey()).add(part.version());
        new TreeMap<>(fields).forEach((name, value) -> digest.add(name).add(value));
        return digest.hex();
    }

    /** Parts with their own versions. */
    public Answer open(Address address) {
        return open(address, Optional.empty());
    }

    /**
     * @param itemVersion the version of the item, for parts that it fixes. Empty for parts with their own versions
     */
    public Answer open(Address address, Optional<String> itemVersion) {
        var selected = selected(address);
        boolean whole = address.partKey().isEmpty();
        if (!whole && selected.size() != 1) return Gap.UNAVAILABLE;
        var version = itemVersion.orElseGet(() -> version(address, selected));
        var asked = itemVersion.isPresent() ? address.itemVersion() : address.version();
        if (asked.filter(v -> !version.equals(v)).isPresent()) return Gap.UNAVAILABLE;
        var others = new HashSet<PersonIdentity>();
        for (var part : selected) others.addAll(writers.getOrDefault(part.partKey(), Set.of()));
        return new Content(
                new ItemContent(
                        address.item(),
                        version,
                        whole ? fields : Map.of(),
                        List.of(),
                        Map.of(),
                        Optional.empty(),
                        selected),
                others,
                whole ? gap : Optional.empty(),
                whole ? missing : Optional.empty());
    }

    public Candidates search(Search search) {
        return search(search, Optional.empty());
    }

    /** Each part whose words or fields have the text, with the first location of the text in its words. */
    public Candidates search(Search search, Optional<String> itemVersion) {
        var root = search.root();
        var page = search.page();
        var selected = selected(root);
        var version = itemVersion.orElseGet(() -> version(root, selected));
        var asked = itemVersion.isPresent() ? root.itemVersion() : root.version();
        if (asked.filter(v -> !version.equals(v)).isPresent()) return Candidates.gap(Gap.UNAVAILABLE);
        var text = search.text();
        var passages = new HashMap<Address, List<Set<PersonIdentity>>>();
        var items = selected.stream()
                .flatMap(part -> {
                    var address = root.part(part.partType(), part.partKey()).at(part.version());
                    if (text.isEmpty()) return Stream.of(Map.entry(address, part));
                    var found = part.find(text);
                    if (found.isPresent()) return Stream.of(Map.entry(address.at(found.get()), part));
                    return part.fields().values().stream().anyMatch(value -> contains(value, text))
                            ? Stream.of(Map.entry(address, part))
                            : Stream.empty();
                })
                .skip(page.offset())
                .limit(page.limit() + 1L)
                .map(result -> {
                    var by = result.getValue().by();
                    passages.put(result.getKey(), List.of(by == null ? Set.of() : Set.of(by.writer())));
                    return result.getKey();
                })
                .toList();
        var next = items.size() <= page.limit()
                ? Optional.<Page>empty()
                : Optional.of(new Page(page.offset() + page.limit(), page.limit()));
        var open =
                next.isPresent() || (page.offset() > 0 && root.version().isEmpty()) ? Optional.of(Gap.INCOMPLETE) : gap;
        return new Candidates(
                        items.stream().limit(page.limit()).toList(),
                        open,
                        next,
                        open.isEmpty() ? Optional.of(version) : Optional.empty())
                .matching(passages);
    }

    private static boolean contains(String value, String text) {
        for (int at = 0; at + text.length() <= value.length(); at++)
            if (value.regionMatches(true, at, text, 0, text.length())) return true;
        return false;
    }

    /** The field of a comment that names its thread. Where a thread is a part, this is the key of that part. */
    public static final String THREAD = "thread";

    /**
     * Each comment as a message of its thread. A comment without a writer or a time has no place in the order, so it
     * is left out. Then the item is not complete.
     *
     * @param thread the name that an event gives the thread
     */
    public Messages messages(String item, UnaryOperator<String> thread, Predicate<String> top) {
        var messages = new ArrayList<Posted>();
        for (var part : parts) {
            var by = part.by();
            var name = Optional.ofNullable(part.fields().get(THREAD)).map(thread);
            if (by == null || by.time() == null || name.isEmpty()) continue;
            messages.add(new Posted(
                    item,
                    name.get(),
                    part.partKey(),
                    top.test(name.get()),
                    by.writer(),
                    by.name(),
                    by.time(),
                    part.content(),
                    false));
        }
        boolean all = gap.isEmpty() && messages.size() == parts.size();
        return new Messages(messages, all ? Set.of(item) : Set.of());
    }
}
