package de.tum.cit.aet.hephaestus.work.item;

import de.tum.cit.aet.hephaestus.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Follow;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Located;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Matches;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Page;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ItemRelations {
    private final RelationRows rows;
    private final ObjectProvider<ItemReaders> readers;

    public record Target(Address address, Optional<String> place, String sourcePlace) {
        public Target {
            if (sourcePlace.isBlank() || place.filter(String::isBlank).isPresent())
                throw new IllegalArgumentException("Invalid relation place");
        }
    }

    /**
     * The caller has read the complete part at this version under the source connection's write fence.
     * @return whether the set of linked items changed
     */
    @Transactional
    public boolean replace(long workspaceId, long connectionId, Address source, String relation, List<Target> targets) {
        if (relation.isBlank() || source.version().isEmpty()) throw new IllegalArgumentException("Missing relation or version");
        if (relation.equals("parent") && targets.stream().anyMatch(t -> t.address().item().equals(source.item())))
            return false;
        return rows.replace(workspaceId, connectionId, source, relation, targets.stream()
                .filter(target -> !target.address().item().equals(source.item()))
                .distinct()
                .toList());
    }

    private record Destination(long connectionId, Address address, Optional<String> place) {}

    /** Check the audience on both sides before grouping occurrences and taking a page. */
    public Matches follow(Authorized reader, Follow query) {
        var root = query.root();
        var before = reader.visibility(root);
        if (before.isEmpty()) return refused();
        var sources = new LinkedHashMap<Long, Authorized>();
        sources.put(reader.connectionId(), reader);
        // Native relations require one connection that reads both ends. Mentions can cross tools.
        if (query.relation().equals("mentions")) {
            for (var linked : readers.getObject().linked(reader)) {
                if (linked.workspaceId() == reader.workspaceId()) sources.putIfAbsent(linked.connectionId(), linked);
            }
        }
        var found = new LinkedHashMap<Destination, LinkedHashSet<String>>();
        for (var edge : rows.links(reader.workspaceId(), reader.connectionId(), query)) {
            var other = query.incoming() ? edge.source() : edge.target();
            var place = query.incoming() ? Optional.of(edge.sourcePlace()) : edge.targetPlace();
            for (var candidate : sources.values()) {
                if (query.incoming() && candidate.connectionId() != edge.connectionId()) continue;
                try {
                    if (!candidate.covers(other)) continue;
                } catch (SecurityException denied) {
                    continue;
                }
                var key = new Destination(candidate.connectionId(), other, place);
                var occurrences = found.computeIfAbsent(key, ignored -> new LinkedHashSet<>());
                if (query.incoming()) edge.targetPlace().ifPresent(occurrences::add);
                else occurrences.add(edge.sourcePlace());
                break;
            }
        }
        if (!reader.visibility(root).equals(before)) return refused();
        var page = query.page();
        int end = page.offset() + page.limit();
        var next = end < found.size() ? Optional.of(new Page(end, page.limit())) : Optional.<Page>empty();
        var items = found.entrySet().stream().skip(page.offset()).limit(page.limit()).map(entry -> {
            var to = entry.getKey();
            return new Located(to.connectionId(), to.address(), to.place(), List.copyOf(entry.getValue()));
        }).toList();
        // An inaccessible or as yet unimported item can still have a link.
        return new Matches(items, Optional.of(Gap.INCOMPLETE), next, Optional.empty());
    }

    private static Matches refused() {
        return new Matches(List.of(), Optional.of(Gap.REFUSED), Optional.empty(), Optional.empty());
    }
}
