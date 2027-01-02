package de.tum.cit.aet.hephaestus.context.entities.relations;

import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Follow;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Located;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Matches;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.relations.RelationRows.Pending;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ItemRelations {
    private final RelationRows rows;
    private final ObjectProvider<ItemReaders> readers;

    /** @param from the word of the tool for this fact of the item, such as {@code duplicateOf} */
    public record Target(Address address, String from) {
        public Target {
            if (from.isBlank()) throw new IllegalArgumentException("Invalid relation source");
        }
    }

    /** The caller has read the complete part at this version under the source connection's write fence. */
    @Transactional
    public boolean replace(long workspaceId, long connectionId, Address source, String relation, List<Target> targets) {
        if (relation.isBlank() || source.version().isEmpty())
            throw new IllegalArgumentException("Missing relation or version");
        if (relation.equals("parent")
                && targets.stream().anyMatch(t -> t.address().item().equals(source.item()))) return false;
        // The tool states a relation between two items once, whatever words it has for it.
        var facts = new LinkedHashMap<Address, Target>();
        for (var target : targets)
            if (!target.address().item().equals(source.item())) facts.putIfAbsent(target.address(), target);
        return rows.replace(workspaceId, connectionId, source, relation, List.copyOf(facts.values()));
    }

    @Transactional
    public void clear(long workspace, long connection, long item, PartType type) {
        rows.lockLinks(workspace);
        rows.identify(workspace, connection, item, List.of());
        rows.clear(workspace, connection, item, type.wire());
    }

    /**
     * Parse text under its own origin. Links may resolve on other connections of the same workspace. The source names
     * a part type, and the content has its parts. An item without text is a source without parts: links lead to it.
     */
    @Transactional
    public void mentions(Authorized reader, Address source, ItemContent content, List<URI> own, boolean imported) {
        if ((source.partType().isEmpty() && !content.parts().isEmpty())
                || !source.item().equals(content.item())
                || !source.version().equals(Optional.of(content.version())))
            throw new IllegalArgumentException("The text does not belong to this version");
        long workspace = reader.workspaceId();
        long connection = reader.connectionId();
        var links = new LinkedHashMap<URI, Set<String>>();
        for (var part : content.parts()) {
            if (part.format() == ItemContent.Format.UNREADABLE || part.format() == ItemContent.Format.CODE) continue;
            var urls = new LinkedHashSet<>(part.links());
            urls.addAll(ItemContent.urls(part.content()));
            if (!own.isEmpty()) urls.addAll(reader.references(own.getFirst(), part.content()));
            for (var url : urls)
                links.computeIfAbsent(url, ignored -> new LinkedHashSet<>()).add(part.partKey());
        }
        var keys = own.stream()
                .flatMap(uri -> reader.destination(uri).stream())
                .map(ItemContent.Destination::key)
                .distinct()
                .sorted()
                .toList();
        var pending = new LinkedHashSet<Pending>();
        if (!links.isEmpty()) {
            for (var candidate : readers.getObject().linked(reader)) {
                if (candidate.workspaceId() != workspace) continue;
                links.forEach((url, places) -> candidate
                        .destination(url)
                        .filter(to -> !keys.contains(to.key()))
                        .ifPresent(to -> {
                            for (var place : places) pending.add(new Pending(to, place));
                        }));
            }
        }
        rows.lockLinks(workspace);
        var resolve = new LinkedHashSet<String>();
        if (imported && rows.identify(workspace, connection, Long.parseLong(source.item()), keys)) resolve.addAll(keys);
        rows.replace(workspace, connection, source, "mentions", List.of());
        for (var link : pending) {
            rows.pending(workspace, connection, source, link);
            resolve.add(link.target().key());
        }
        for (var key : resolve) rows.lookup(workspace, key).ifPresent(target -> rows.arrived(workspace, target, key));
    }

    public enum Inventory {
        BLOCKED_BY("blocks"),
        BLOCKING("blocks"),
        RELATED("related");

        final String relation;

        Inventory(String relation) {
            this.relation = relation;
        }
    }

    /** The provider listed every link on this side. A related pair is stored once, in item order. */
    @Transactional
    public int replaceIssues(long workspace, long connection, Address issue, Inventory side, List<Address> peers) {
        return rows.issues(workspace, connection, issue, side, peers, null);
    }

    /** A webhook adds or removes one blocker. It says nothing about other blockers. */
    @Transactional
    public void blocker(long workspace, long connection, Address issue, Address blocker, boolean add) {
        rows.issues(workspace, connection, issue, Inventory.BLOCKED_BY, List.of(blocker), add);
    }

    private record Destination(long connectionId, Address address) {}

    /** Check the audience on both sides before grouping occurrences and taking a page. */
    public Matches follow(Authorized reader, Follow query) {
        var root = query.root();
        var before = reader.visibility(root);
        if (before.isEmpty()) return refused();
        // A stored relation has no version of the whole item. So the item says whether its version is still read.
        if (root.partType().isEmpty()
                && root.version().isPresent()
                && reader.open(root).equals(Gap.UNAVAILABLE)) return Matches.gap(Gap.UNAVAILABLE);
        var sources = new LinkedHashMap<Long, Authorized>();
        sources.put(reader.connectionId(), reader);
        // Native relations require one connection that reads both ends. Mentions can cross tools.
        if (query.relation().equals("mentions")) {
            for (var linked : readers.getObject().linked(reader)) {
                if (linked.workspaceId() == reader.workspaceId()) sources.putIfAbsent(linked.connectionId(), linked);
            }
        }
        var found = new LinkedHashMap<Destination, LinkedHashSet<ItemContent.PartRef>>();
        var facts = new HashMap<Destination, Map<String, String>>();
        var links = new ArrayList<>(rows.links(reader.workspaceId(), reader.connectionId(), query));
        if (query.relation().equals("related")) {
            var reverse = new Follow(root, query.relation(), !query.incoming(), query.page());
            links.addAll(rows.links(reader.workspaceId(), reader.connectionId(), reverse));
        }
        for (var edge : links) {
            boolean incoming = root.item().equals(edge.target().item());
            // The part that states the relation. A fact of the item, such as its parent, has none.
            var source = edge.source();
            var stating = source.part();
            var other = incoming ? source : edge.target();
            for (var candidate : sources.values()) {
                if (incoming && candidate.connectionId() != edge.connectionId()) continue;
                try {
                    if (!candidate.covers(other)) continue;
                } catch (SecurityException denied) {
                    continue;
                }
                var destination = new Destination(candidate.connectionId(), other);
                var occurrences = found.computeIfAbsent(destination, ignored -> new LinkedHashSet<>());
                facts.putIfAbsent(destination, edge.fields());
                if (!incoming) stating.ifPresent(occurrences::add);
                break;
            }
        }
        boolean unresolved = !query.incoming()
                && query.relation().equals("mentions")
                && rows.unresolved(reader.workspaceId(), reader.connectionId(), root);
        if (!reader.visibility(root).equals(before)) return refused();
        var page = query.page();
        int end = page.offset() + page.limit();
        var next = end < found.size() ? Optional.of(new Page(end, page.limit())) : Optional.<Page>empty();
        var items = found.entrySet().stream()
                .skip(page.offset())
                .limit(page.limit())
                .map(entry -> {
                    var to = entry.getKey();
                    return new Located(
                            to.connectionId(),
                            to.address(),
                            List.copyOf(entry.getValue()),
                            facts.getOrDefault(to, Map.of()));
                })
                .toList();
        // An inaccessible or as yet unimported item can still have a link.
        return new Matches(
                items,
                Optional.of(unresolved && next.isEmpty() ? Gap.UNRESOLVED : Gap.INCOMPLETE),
                next,
                Optional.empty());
    }

    private static Matches refused() {
        return Matches.gap(Gap.REFUSED);
    }
}
