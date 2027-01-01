package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.connections.connection.ItemReaders.Purpose;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Follow;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Located;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Matches;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.WorkReads;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
class ItemEvidence implements WorkReads {
    private static final JsonMapper JSON = EvidenceService.JSON;
    private final ItemReaders readers;
    private final ArtifactIndex index;
    private final PersonDataCopyFence fence;
    private final @Nullable SharedParts parts;
    private final @Nullable ChangeInventory changesIndex;

    ItemEvidence(
            ItemReaders readers,
            ArtifactIndex index,
            PersonDataCopyFence fence,
            Clock clock,
            @Nullable EvidenceObjects objects) {
        this.readers = readers;
        this.index = index;
        this.fence = fence;
        parts = objects == null ? null : new SharedParts(index, objects, clock);
        changesIndex = objects == null
                ? null
                : new ChangeInventory(this, new SharedParts(index, objects, clock, "inventory"));
    }

    @Override
    public Authorized bind(long workspaceId, long connectionId, long accountId, Purpose purpose) {
        return readers.bind(workspaceId, connectionId, accountId, purpose);
    }

    @Override
    public Matches find(long workspaceId, String provider, long accountId, Purpose purpose, Find query) {
        return readers.find(workspaceId, provider, accountId, purpose, query);
    }

    @Override
    public Capture captureChanges(long workspaceId, long connectionId, UUID cause, Address changes) {
        if (changes.version().isEmpty() || changes.member().isPresent()) throw new IllegalArgumentException();
        if (changesIndex == null) return new Capture(0, Optional.of(Gap.UNAVAILABLE));
        try (var _ = fence.capture()) {
            var read = new Read(bind(workspaceId, connectionId, 0, Purpose.WORK), cause, Owner.WORK);
            var listing = changesIndex.load(read, changes);
            return new Capture(listing.files().size(), listing.gap());
        } catch (SecurityException denied) {
            return new Capture(0, Optional.of(Gap.REFUSED));
        }
    }

    @Override
    public ItemParts.Candidates search(Read read, Search query) {
        var root = query.root();
        var kind = read.reader().kinds().get(root.kind());
        if (!root.part().equals("change") || kind == null || !kind.common().equals("change"))
            return WorkReads.super.search(read, query);
        if (changesIndex == null) return ChangeInventory.gap(Gap.UNAVAILABLE);
        try (var _ = fence.capture()) {
            return changesIndex.search(read, query);
        } catch (SecurityException denied) {
            return ChangeInventory.gap(Gap.REFUSED);
        }
    }

    record Body(ItemContent content, Optional<Gap> gap, List<PersonIdentity> writers, Optional<Image> image) {}

    static String identity(Authorized reader, Address address, String visibility) {
        return new CanonicalDigest()
                .add(reader.provider())
                .add(Long.toString(reader.workspaceId()))
                .add(Long.toString(reader.connectionId()))
                .add(JSON.writeValueAsString(address))
                .add(visibility)
                .hex();
    }

    private record Projection(UUID object, long connectionId, Address address, String identity) {}

    @Override
    public void requireVisible(Read original, long viewer, Set<UUID> inputs) {
        var root = original.reader();
        long workspace = root.workspaceId();
        var sources = new HashMap<Long, Authorized>();
        for (var linked : readers.linked(root)) sources.put(linked.connectionId(), linked);
        sources.put(root.connectionId(), root);
        var viewers = new HashMap<Long, Authorized>();
        var missing = new HashSet<>(inputs);
        for (var row : index.projections(workspace, inputs)) {
            var part = JSON.treeToValue(row, Projection.class);
            if (!missing.remove(part.object())) throw new SecurityException();
            var source = sources.get(part.connectionId());
            if (source == null || !visible(source, part)) throw new SecurityException();
            if (viewer != root.accountId()) {
                var current =
                        viewers.computeIfAbsent(part.connectionId(), id -> bind(workspace, id, viewer, Purpose.VIEW));
                if (!visible(current, part)) throw new SecurityException();
            }
        }
        if (!missing.isEmpty()) throw new SecurityException();
    }

    private static boolean visible(Authorized reader, Projection part) {
        return reader.visibility(part.address())
                .map(projection -> identity(reader, part.address(), projection))
                .filter(part.identity()::equals)
                .isPresent();
    }

    static String authority(Read read) {
        return new CanonicalDigest()
                .add(read.owner().name())
                .add(read.cause().toString())
                .add(Long.toString(read.reader().accountId()))
                .add(Long.toString(read.reader().connectionId()))
                .hex();
    }

    @Override
    public Result open(Read read, Address address) {
        if (parts == null) return new Unread(Gap.UNAVAILABLE);
        var reader = read.reader();
        try (var _ = fence.capture()) {
            var visibility = reader.visibility(address);
            if (visibility.isEmpty()) return new Unread(Gap.REFUSED);
            if (address.version().isPresent()) {
                var known = index.version(reader.workspaceId(), identity(reader, address, visibility.get()));
                if (known.isPresent()) return stored(read, new Reference(address, known.get()), parts);
            }
            var answer = reader.open(address);
            if (answer instanceof Gap gap) return new Unread(gap);
            var content = (Content) answer;
            var exact = address.at(content.value().version());
            var writers = content.writers().stream()
                    .sorted(Comparator.comparing(SourceDependencies::writer))
                    .toList();
            Optional<Image> image = Optional.empty();
            var gap = content.gap();
            if (content.value().parts().stream().anyMatch(part -> part.kind() == ItemContent.Kind.IMAGE)) {
                if (exact.member().isPresent() && content.value().parts().size() == 1) {
                    var fetched = reader.image(exact);
                    if (fetched instanceof Gap refused) return new Unread(refused);
                    var bytes = ((ItemParts.Image) fetched).bytes();
                    if (bytes.length > ItemParts.MAX_IMAGE_BYTES) return new Unread(Gap.TOO_LARGE);
                    image = EvidenceImage.decode(bytes);
                    if (image.isEmpty()) return new Unread(Gap.UNSUPPORTED);
                } else gap = Optional.of(Gap.INCOMPLETE);
            }
            var body = JSON.writeValueAsString(new Body(content.value(), gap, writers, image));
            if (body.getBytes(StandardCharsets.UTF_8).length > ObjectKey.CAPACITY) return new Unread(Gap.TOO_LARGE);
            var dependencies = new TreeSet<String>();
            dependencies.add(
                    SourceDependencies.connection(reader.workspaceId(), reader.connectionId(), reader.provider()));
            dependencies.add(SourceDependencies.item(reader.workspaceId(), Long.parseLong(address.item())));
            content.writers().forEach(writer -> dependencies.add(SourceDependencies.writer(writer)));
            var id = identity(reader, exact, visibility.get());
            var row = parts.keep(
                    reader.workspaceId(),
                    id,
                    body,
                    image.isEmpty(),
                    List.copyOf(dependencies),
                    List.of(),
                    () -> visibility.equals(reader.visibility(exact)));
            var text = parts.decrypt(reader.workspaceId(), id, row);
            return record(read, new Reference(exact, row.id()), visibility, text);
        } catch (SecurityException denied) {
            return new Unread(Gap.REFUSED);
        }
    }

    @Override
    public Result open(Read read, Reference reference) {
        if (parts == null) return new Unread(Gap.UNAVAILABLE);
        try (var _ = fence.capture()) {
            return stored(read, reference, parts);
        } catch (SecurityException denied) {
            return new Unread(Gap.REFUSED);
        }
    }

    private Result stored(Read read, Reference reference, SharedParts store) {
        var reader = read.reader();
        var address = reference.address();
        long workspace = reader.workspaceId();
        var visibility = reader.visibility(address);
        if (visibility.isEmpty()) return new Unread(Gap.REFUSED);
        var identity = identity(reader, address, visibility.get());
        var text = store.open(workspace, identity, reference.object());
        return record(read, reference, visibility, text);
    }

    private Result record(Read read, Reference reference, Optional<String> visibility, String text) {
        var reader = read.reader();
        var address = reference.address();
        long workspace = reader.workspaceId();
        var body = JSON.readValue(text, Body.class);
        if (!address.item().equals(body.content().item())
                || !address.version().equals(Optional.of(body.content().version()))
                || !visibility.equals(reader.visibility(address))) return new Unread(Gap.REFUSED);
        var targets = links(reader, body.content(), false).stream()
                .map(item -> target(item.connectionId(), item.address()))
                .distinct()
                .sorted()
                .toList();
        if (!visibility.equals(reader.visibility(address))) return new Unread(Gap.REFUSED);
        index.recordRead(
                workspace,
                reference.object(),
                read.owner().name(),
                read.cause(),
                authority(read),
                JSON.valueToTree(new Occurrence(reader.connectionId(), address, targets)),
                read.owner() == Owner.WORK ? reader.connectionId() : null);
        return new Opened(reference, body.content(), body.gap(), body.image(), body.writers());
    }

    @Override
    public void endTrace(long workspaceId, UUID cause) {
        index.endTrace(workspaceId, cause);
    }

    @Override
    public void release(long workspaceId, Owner kind, UUID ownerId) {
        index.release(workspaceId, kind.name(), ownerId);
    }

    private List<Reference> recorded(Read read) {
        return index.reads(read.reader().workspaceId(), authority(read)).stream()
                .map(node -> JSON.treeToValue(node, Reference.class))
                .toList();
    }

    @Override
    public Optional<Reference> previous(Read read, Address address) {
        var prior = index.previous(read.reader().workspaceId(), authority(read), JSON.valueToTree(address))
                .map(node -> JSON.treeToValue(node, Reference.class));
        if (prior.isEmpty()) return Optional.empty();
        var original = prior.get().address();
        if (!read.reader().covers(original)
                || (address.version().isPresent() && !address.version().equals(original.version())))
            throw new SecurityException();
        return prior;
    }

    @Override
    public List<Reference> references(Read read) {
        return recorded(read).stream()
                .filter(ref -> read.reader().covers(ref.address()))
                .toList();
    }

    private record Occurrence(long connectionId, Address address, List<String> targets) {}

    private record Incoming(long connectionId, Address address, UUID object) {}

    private static String target(long connection, Address address) {
        return connection + "/" + address.item();
    }

    private List<Located> links(Authorized root, ItemContent content, boolean follow) {
        var urls = content.parts().stream()
                .flatMap(part -> part.links().stream())
                .distinct()
                .limit(100)
                .toList();
        if (urls.isEmpty()) return List.of();
        var result = new LinkedHashSet<Located>();
        for (var reader : readers.linked(root)) {
            for (var url : urls)
                (follow ? reader.resolve(url) : reader.match(url))
                        .ifPresent(to -> result.add(new Located(reader.connectionId(), to.address(), to.place())));
        }
        return List.copyOf(result);
    }

    @Override
    public Matches followLinks(Read read, Follow query) {
        var reader = read.reader();
        var root = query.root();
        if (!query.relation().equals("links") || parts == null) return missing(Gap.UNSUPPORTED);
        try {
            var before = reader.visibility(root);
            if (before.isEmpty()) return missing(Gap.REFUSED);
            List<Located> found;
            if (query.incoming()) {
                try (var _ = fence.capture()) {
                    found = incoming(reader, root, parts);
                }
            } else {
                var result = open(read, root);
                if (!(result instanceof Opened opened)) return missing(((Unread) result).reason());
                found = links(reader, opened.content(), true);
            }
            if (!before.equals(reader.visibility(root))) return missing(Gap.REFUSED);
            var page = query.page();
            int end = page.offset() + page.limit();
            var next = end < found.size() ? Optional.of(new Page(end, page.limit())) : Optional.<Page>empty();
            // The occurrence index covers stored parts only. It cannot prove the absence of a link.
            return new Matches(
                    found.stream().skip(page.offset()).limit(page.limit()).toList(),
                    Optional.of(Gap.INCOMPLETE),
                    next,
                    Optional.empty());
        } catch (SecurityException refused) {
            return missing(Gap.REFUSED);
        }
    }

    private List<Located> incoming(Authorized root, Address address, SharedParts store) {
        var sources = readers.linked(root);
        var found = new LinkedHashSet<Located>();
        var candidates = index.referring(root.workspaceId(), target(root.connectionId(), address));
        for (var entry : candidates) {
            var from = JSON.treeToValue(entry, Incoming.class);
            var source = sources.stream()
                    .filter(r -> r.connectionId() == from.connectionId())
                    .findFirst();
            if (source.isEmpty()) continue;
            var reader = source.get();
            if (!reader.covers(from.address())) continue;
            var projection = reader.visibility(from.address());
            if (projection.isEmpty()) continue;
            var id = identity(reader, from.address(), projection.get());
            String text;
            try {
                text = store.open(root.workspaceId(), id, from.object());
            } catch (SecurityException differentProjection) {
                continue;
            }
            var body = JSON.readValue(text, Body.class);
            for (var part : body.content().parts()) {
                boolean matches = part.links().stream()
                        .limit(100)
                        .flatMap(url -> root.resolve(url).stream())
                        .map(ItemContent.Target::address)
                        .anyMatch(to -> to.item().equals(address.item())
                                && to.kind().equals(address.kind())
                                && to.part().equals(address.part())
                                && to.member().equals(address.member())
                                && (address.version().isEmpty()
                                        || address.version().equals(to.version())));
                if (matches && projection.equals(reader.visibility(from.address())) && reader.covers(from.address()))
                    found.add(new Located(from.connectionId(), from.address(), Optional.of(part.place())));
            }
        }
        return List.copyOf(found);
    }

    private static Matches missing(Gap reason) {
        return new Matches(List.of(), Optional.of(reason), Optional.empty(), Optional.empty());
    }
}
