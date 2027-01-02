package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.ChangePage;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.Opened;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.Owner;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.Read;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.Reference;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.Result;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.Unread;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;

/** A provider can stop serving a revision after a push. Keep its file order and the exact objects opened at capture. */
record ChangeInventory(WorkReads work, SharedParts store) {
    private record File(String path, UUID object) {
        Address address(Address root) {
            return root.part(PartType.CHANGED_FILE, path);
        }

        /** What was opened is kept at the version of the item, also when the list names the two ends of the change. */
        Reference reference(Address root) {
            return new Reference(address(root).at(root.itemVersion().orElseThrow()), object);
        }
    }

    record Listing(List<File> files, Optional<Gap> gap) {}

    Listing load(Read read, Address root) {
        return ChangePage.capture(() -> listing(read, root));
    }

    private Listing listing(Read read, Address root) {
        var reader = read.reader();
        var visibility = reader.visibility(root).orElseThrow(SecurityException::new);
        long workspace = reader.workspaceId();
        var identity = new CanonicalDigest()
                .add("files")
                .add(ItemEvidence.identity(reader, root, visibility))
                .hex();
        var index = store.index();
        var authority = new CanonicalDigest()
                .add("files")
                .add(ItemEvidence.authority(read))
                .hex();
        if (read.saved()) {
            var held = index.reads(workspace, authority).stream()
                    .filter(row -> identity.equals(row.required("address").asString()))
                    .toList();
            if (held.size() != 1) return new Listing(List.of(), Optional.of(Gap.UNAVAILABLE));
            var stored = UUID.fromString(held.getFirst().required("object").asString());
            var saved = EvidenceService.JSON.readValue(store.open(workspace, identity, stored), Listing.class);
            if (!reader.visibility(root).equals(Optional.of(visibility))) throw new SecurityException();
            return saved;
        }
        var known = index.version(workspace, identity);
        UUID id;
        Listing listing;
        if (known.isPresent()) {
            id = known.orElseThrow();
            listing = EvidenceService.JSON.readValue(store.open(workspace, identity, id), Listing.class);
            if (read.owner() == Owner.WORK) {
                for (var file : listing.files()) {
                    if (work.open(read, file.reference(root)) instanceof Unread missing)
                        return new Listing(List.of(), Optional.of(missing.reason()));
                }
            }
        } else {
            var dependencies = new TreeSet<String>();
            dependencies.add(SourceDependencies.connection(workspace, reader.connectionId(), reader.provider()));
            dependencies.add(SourceDependencies.item(workspace, Long.parseLong(root.item())));
            var files = new ArrayList<File>();
            var paths = new HashSet<String>();
            var page = new Page(0, 100);
            var gap = Optional.<Gap>empty();
            while (true) {
                var response = reader.search(new Search(root, "", page));
                if (response.gap().equals(Optional.of(Gap.REFUSED))) throw new SecurityException();
                for (var address : response.items()) {
                    var path = address.partKey();
                    if (path.isEmpty()
                            || !paths.add(path.orElseThrow())
                            || !address.kind().equals(root.kind())
                            || !address.item().equals(root.item())
                            || !address.is(PartType.CHANGED_FILE)
                            || address.location().isPresent()
                            || !address.itemVersion().equals(root.itemVersion()))
                        return new Listing(files, Optional.of(Gap.INCOMPLETE));
                    var answer = work.open(read, address);
                    if (answer instanceof Unread missing) {
                        if (missing.reason() == Gap.REFUSED) throw new SecurityException();
                        return new Listing(files, Optional.of(missing.reason()));
                    }
                    var opened = (Opened) answer;
                    if (opened.gap().isPresent()) gap = opened.gap();
                    opened.writers().forEach(writer -> dependencies.add(SourceDependencies.writer(writer)));
                    files.add(new File(path.orElseThrow(), opened.reference().object()));
                }
                if (response.next().isEmpty()) {
                    if (!response.completeAt().equals(root.version()))
                        return new Listing(files, response.gap().or(() -> Optional.of(Gap.INCOMPLETE)));
                    break;
                }
                var next = response.next().orElseThrow();
                if (next.offset() <= page.offset()) return new Listing(files, Optional.of(Gap.INCOMPLETE));
                page = next;
            }
            listing = new Listing(files, gap);
            var text = EvidenceService.JSON.writeValueAsString(listing);
            if (text.getBytes(StandardCharsets.UTF_8).length > ObjectKey.CAPACITY)
                return new Listing(files, Optional.of(Gap.TOO_LARGE));
            id = store.keep(
                            workspace,
                            identity,
                            text,
                            true,
                            List.copyOf(dependencies),
                            List.of(),
                            () -> reader.visibility(root).equals(Optional.of(visibility)))
                    .id();
        }
        if (!reader.visibility(root).equals(Optional.of(visibility))) throw new SecurityException();
        var address = EvidenceService.JSON.createObjectNode();
        boolean workOwner = read.owner() == Owner.WORK;
        if (workOwner) address.set("address", EvidenceService.JSON.valueToTree(root));
        else address.put("address", identity);
        index.recordRead(
                workspace,
                id,
                read.referenceKind(),
                read.cause(),
                authority,
                address,
                workOwner ? reader.connectionId() : null);
        return listing;
    }

    Candidates search(Read read, Search query) {
        var requested = query.root();
        var root = Address.item(requested.kind(), requested.item()).parts(PartType.CHANGED_FILE);
        if (requested.version().isPresent()) root = root.at(requested.version().orElseThrow());
        else {
            // A file names the two ends of the change. The list stands at the version of the item, as a capture does.
            var current = read.reader().search(new Search(root, "", new Page(0, 1)));
            var version = current.items().stream()
                    .findFirst()
                    .flatMap(Address::itemVersion)
                    .or(current::completeAt);
            if (version.isEmpty()) return gap(current.gap().orElse(Gap.UNAVAILABLE));
            root = root.at(version.orElseThrow());
        }
        var listing = load(read, root);
        var text = query.text().toLowerCase(Locale.ROOT);
        var matches = new ArrayList<Address>();
        int offset = query.page().offset();
        while (offset < listing.files().size() && matches.size() < query.page().limit()) {
            var file = listing.files().get(offset++);
            if (requested.partKey().isPresent()
                    && !requested.partKey().orElseThrow().equals(file.path())) continue;
            var address = file.address(root);
            if (read.reader().visibility(address).isEmpty()) return gap(Gap.REFUSED);
            boolean pathMatches = file.path().toLowerCase(Locale.ROOT).contains(text);
            Result opened = null;
            if (read.saving() || !pathMatches || !text.isEmpty()) {
                opened = work.open(read, file.reference(root));
                if (opened instanceof Unread missing) return gap(missing.reason());
                if (!pathMatches
                        && ((Opened) opened)
                                .content().parts().stream()
                                        .noneMatch(part -> part.content()
                                                .toLowerCase(Locale.ROOT)
                                                .contains(text))) continue;
            }
            // A match in the words of a file names its first location. A match in the path names the file.
            var found = text.isEmpty() || !(opened instanceof Opened content)
                    ? Optional.<Location>empty()
                    : content.content().parts().stream()
                            .flatMap(part -> part.find(query.text()).stream())
                            .findFirst();
            matches.add(found.map(address::at).orElse(address));
        }
        if (offset < listing.files().size())
            return new Candidates(
                    matches,
                    Optional.of(Gap.INCOMPLETE),
                    Optional.of(new Page(offset, query.page().limit())),
                    Optional.empty());
        return new Candidates(
                matches, listing.gap(), Optional.empty(), listing.gap().isEmpty() ? root.version() : Optional.empty());
    }

    static Candidates gap(Gap reason) {
        return new Candidates(List.of(), Optional.of(reason), Optional.empty(), Optional.empty());
    }
}
