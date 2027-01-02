package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Follow;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Matches;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.Opened;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.Read;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;

/** Only saving can ask providers for work. Later requests use the same objects and check current access. */
record CaseParts(WorkReads work, ItemReaders readers, SharedParts receipts) {
    private static final Page FIRST = new Page(0, 25);

    void save(Read read, String kind, String item, String revision) {
        var connections = connections(read);
        var selected = parts(read, kind, item, Optional.of(revision));
        CapturedReferences.endRoot();
        if (selected.isEmpty()) throw new SecurityException();
        var linked = new LinkedHashSet<Target>();
        for (var address : selected) {
            var declaration = read.reader().describe(address).orElseThrow(SecurityException::new);
            var names = new TreeSet<>(declaration.relations().keySet());
            names.remove("links");
            // The home of the work is opened when a Workflow asks for it, never at each capture.
            names.remove("contained_in");
            names.add("mentions");
            for (var name : names)
                for (boolean incoming : List.of(false, true)) {
                    var query = new Follow(address, name, incoming, FIRST);
                    while (true) {
                        var found = work.follow(read, query);
                        keep(read, query, found, connections);
                        for (var candidate : found.items())
                            linked.add(new Target(candidate.connectionId(), candidate.address()));
                        if (found.next().isEmpty()) break;
                        var next = found.next().orElseThrow();
                        if (next.offset() <= query.page().offset()) throw new SecurityException();
                        query = new Follow(address, name, incoming, next);
                    }
                }
        }
        var expanded = new LinkedHashSet<String>();
        expanded.add(read.reader().connectionId() + ":" + item);
        for (var target : linked) {
            var address = target.address();
            var reader = connections.get(target.connection());
            if (reader == null || !reader.covers(address)) throw new SecurityException();
            var other = new Read(reader, read.cause(), read.owner(), true);
            if (work.previous(other, address).isEmpty()) work.open(other, address);
            if (expanded.add(target.connection() + ":" + address.item()))
                parts(other, address.kind(), address.item(), Optional.empty());
        }
    }

    private record Target(long connection, Address address) {}

    private Map<Long, Authorized> connections(Read read) {
        var result = new HashMap<Long, Authorized>();
        var root = read.reader();
        for (var reader : readers.linked(root))
            if (reader.workspaceId() == root.workspaceId()) result.put(reader.connectionId(), reader);
        result.put(root.connectionId(), root);
        return result;
    }

    /** The item with its fields, then each part of each type that this reader may open. */
    private List<Address> parts(Read read, String kind, String item, Optional<String> revision) {
        var declaration = read.reader().kinds().get(kind);
        if (declaration == null) throw new SecurityException();
        var opened = new ArrayList<Address>();
        var whole = Address.item(kind, item);
        var types = new ArrayList<Optional<PartType>>();
        types.add(Optional.empty());
        declaration.parts().keySet().stream()
                .sorted(Comparator.comparing(PartType::wire))
                .forEach(type -> types.add(Optional.of(type)));
        for (var type : types) {
            var list = type.map(whole::parts).orElse(whole);
            boolean own = type.filter(declaration::ownVersion).isPresent();
            var requested = own || revision.isEmpty() ? list : list.at(revision.orElseThrow());
            if (!read.reader().covers(requested)) continue;
            var prior = work.previous(read, requested);
            var answer = prior.isPresent() ? work.open(read, prior.get()) : work.open(read, requested);
            // A type whose parts cannot be opened together, such as the files of a repository, is still listed.
            var root = answer instanceof Opened saved ? saved.reference().address() : requested;
            if (answer instanceof Opened) opened.add(root);
            if (type.isEmpty()) continue;
            var page = FIRST;
            while (true) {
                var listing = work.search(read, new Search(root.whole(), "", page));
                for (var candidate : listing.items()) {
                    if (candidate.partKey().isPresent()
                            && candidate.item().equals(item)
                            && candidate.kind().equals(kind)
                            && candidate.partType().equals(type)
                            && work.previous(read, candidate).isEmpty()) work.open(read, candidate);
                }
                if (listing.next().isEmpty()) break;
                var next = listing.next().orElseThrow();
                if (next.offset() <= page.offset()) throw new SecurityException();
                page = next;
            }
        }
        return opened;
    }

    private static String key(Read read, Follow query) {
        return new CanonicalDigest()
                .add(ItemEvidence.authority(read))
                .add(EvidenceService.JSON.writeValueAsString(query))
                .hex();
    }

    private void keep(Read read, Follow query, Matches found, Map<Long, Authorized> connections) {
        if (found.items().isEmpty() && found.gap().equals(Optional.of(Gap.UNSUPPORTED))) return;
        var source = read.reader();
        long workspace = source.workspaceId();
        var identity = key(read, query);
        var dependencies = new TreeSet<String>();
        dependencies.add(
                SourceDependencies.item(workspace, Long.parseLong(query.root().item())));
        dependencies.add(SourceDependencies.connection(workspace, source.connectionId(), source.provider()));
        for (var match : found.items()) {
            var receiver = connections.get(match.connectionId());
            if (receiver == null || !receiver.covers(match.address())) throw new SecurityException();
            dependencies.add(SourceDependencies.item(
                    workspace, Long.parseLong(match.address().item())));
            dependencies.add(SourceDependencies.connection(workspace, match.connectionId(), receiver.provider()));
        }
        var row = receipts.keep(
                workspace,
                identity,
                EvidenceService.JSON.writeValueAsString(found),
                true,
                List.copyOf(dependencies),
                List.of(source.accountId()),
                () -> source.covers(query.root()));
        receipts.index()
                .recordRead(
                        workspace,
                        row.id(),
                        read.referenceKind(),
                        read.cause(),
                        identity,
                        EvidenceService.JSON.createObjectNode().put("address", identity),
                        null);
    }

    Matches follow(Read read, Follow query) {
        var source = read.reader();
        long workspace = source.workspaceId();
        var identity = key(read, query);
        var saved = receipts.index().reads(workspace, identity);
        if (saved.size() != 1)
            return new Matches(List.of(), Optional.of(Gap.UNAVAILABLE), Optional.empty(), Optional.empty());
        var id = UUID.fromString(saved.getFirst().required("object").asString());
        var answer = EvidenceService.JSON.readValue(receipts.open(workspace, identity, id), Matches.class);
        var connections = connections(read);
        if (!source.covers(query.root())) throw new SecurityException();
        for (var match : answer.items()) {
            var reader = connections.get(match.connectionId());
            if (reader == null || !reader.covers(match.address())) throw new SecurityException();
        }
        return answer;
    }

    Candidates search(Read read, Search query) {
        var root = query.root();
        var term = query.text().toLowerCase(Locale.ROOT);
        var held = work.references(read);
        var results = new ArrayList<Address>();
        var page = query.page();
        int at = page.offset();
        while (at < held.size() && results.size() < page.limit()) {
            var ref = held.get(at++);
            var address = ref.address();
            if (!address.item().equals(root.item())
                    || !address.kind().equals(root.kind())
                    || address.partKey().isEmpty()
                    || (root.partType().isPresent() && !root.partType().equals(address.partType()))
                    || (root.partKey().isPresent() && !root.partKey().equals(address.partKey()))
                    || address.field().isPresent()) continue;
            if (work.open(read, ref) instanceof Opened opened
                    && (term.isEmpty()
                            || address.partKey()
                                    .orElse("")
                                    .toLowerCase(Locale.ROOT)
                                    .contains(term)
                            || opened.content().parts().stream()
                                    .anyMatch(part -> part.content()
                                            .toLowerCase(Locale.ROOT)
                                            .contains(term)))) results.add(address);
        }
        return new Candidates(
                results,
                Optional.of(Gap.INCOMPLETE),
                at < held.size() ? Optional.of(new Page(at, page.limit())) : Optional.empty(),
                Optional.empty());
    }
}
