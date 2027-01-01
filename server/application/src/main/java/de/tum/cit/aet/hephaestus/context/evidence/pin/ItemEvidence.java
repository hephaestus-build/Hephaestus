package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders.Purpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Follow;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Matches;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRelations;
import de.tum.cit.aet.hephaestus.context.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
class ItemEvidence implements WorkReads {
    private static final JsonMapper JSON = EvidenceService.JSON;
    private final ItemReaders readers;
    private final ItemRelations relations;
    private final ArtifactIndex index;
    private final PersonDataCopyFence fence;
    private final @Nullable SharedParts parts;
    private final @Nullable ChangeInventory changesIndex;
    private final @Nullable CaseParts cases;

    ItemEvidence(
            ItemReaders readers,
            ItemRelations relations,
            ArtifactIndex index,
            PersonDataCopyFence fence,
            Clock clock,
            @Nullable EvidenceObjects objects) {
        this.readers = readers;
        this.relations = relations;
        this.index = index;
        this.fence = fence;
        parts = objects == null ? null : new SharedParts(index, objects, clock);
        cases = objects == null
                ? null
                : new CaseParts(this, readers, new SharedParts(index, objects, clock, "receipt"));
        changesIndex =
                objects == null ? null : new ChangeInventory(this, new SharedParts(index, objects, clock, "inventory"));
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
    public void saveCase(Read read, String kind, String item, String revision) {
        if (cases == null
                || read.owner() != Owner.CASE
                || !read.reader().purpose().equals("CASE")) throw new SecurityException();
        try (var _ = fence.capture()) {
            cases.save(new Read(read.reader(), read.cause(), Owner.CASE, true), kind, item, revision);
        }
    }

    @Override
    public ItemParts.Candidates search(Read read, Search query) {
        var root = query.root();
        var kind = read.reader().kinds().get(root.kind());
        if (!root.part().equals("change") || kind == null || !kind.common().equals("change")) {
            if (read.saved()) return cases == null ? ChangeInventory.gap(Gap.UNAVAILABLE) : cases.search(read, query);
            return WorkReads.super.search(read, query);
        }
        if (changesIndex == null) return ChangeInventory.gap(Gap.UNAVAILABLE);
        try (var _ = fence.capture()) {
            return changesIndex.search(read, query);
        } catch (SecurityException denied) {
            return ChangeInventory.gap(Gap.REFUSED);
        }
    }

    record Body(
            ItemContent content,
            Optional<Gap> gap,
            List<PersonIdentity> writers,
            Map<String, List<PersonIdentity>> authors,
            Optional<Image> image) {
        static Body of(Content content, Optional<Gap> gap, Optional<Image> image) {
            var authors = new TreeMap<String, List<PersonIdentity>>();
            content.authors().forEach((place, people) -> authors.put(place, sorted(people)));
            return new Body(content.value(), gap, sorted(content.writers()), authors, image);
        }

        private static List<PersonIdentity> sorted(Set<PersonIdentity> people) {
            return people.stream()
                    .sorted(Comparator.comparing(SourceDependencies::writer))
                    .toList();
        }

        Content read() {
            return new Content(
                    content,
                    Set.copyOf(writers),
                    authors.entrySet().stream()
                            .collect(Collectors.toMap(Map.Entry::getKey, entry -> Set.copyOf(entry.getValue()))),
                    false,
                    gap);
        }
    }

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
        if (read.saved())
            return previous(read, address)
                    .map(reference -> open(read, reference))
                    .orElse(new Unread(Gap.UNAVAILABLE));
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
            Optional<Image> image = Optional.empty();
            var gap = content.gap();
            if (content.value().parts().stream().anyMatch(part -> part.kind() == ItemContent.Kind.IMAGE)) {
                if (exact.member().isPresent() && content.value().parts().size() == 1) {
                    var fetched = reader.image(exact, content);
                    if (fetched instanceof Gap refused) return new Unread(refused);
                    var bytes = ((ItemParts.Image) fetched).bytes();
                    if (bytes.length > ItemParts.MAX_IMAGE_BYTES) return new Unread(Gap.TOO_LARGE);
                    image = EvidenceImage.decode(bytes);
                    if (image.isEmpty()) return new Unread(Gap.UNSUPPORTED);
                } else gap = Optional.of(Gap.INCOMPLETE);
            }
            return keep(read, exact, visibility, Body.of(content, gap, image), content.withheld());
        } catch (SecurityException denied) {
            return new Unread(Gap.REFUSED);
        }
    }

    private Result keep(Read read, Address exact, Optional<String> visibility, Body body, boolean excerpt) {
        if (parts == null) return new Unread(Gap.UNAVAILABLE);
        var reader = read.reader();
        var text = JSON.writeValueAsString(body);
        if (text.getBytes(StandardCharsets.UTF_8).length > ObjectKey.CAPACITY) return new Unread(Gap.TOO_LARGE);
        var dependencies = new TreeSet<String>();
        dependencies.add(SourceDependencies.connection(reader.workspaceId(), reader.connectionId(), reader.provider()));
        dependencies.add(SourceDependencies.item(reader.workspaceId(), Long.parseLong(exact.item())));
        body.writers().forEach(writer -> dependencies.add(SourceDependencies.writer(writer)));
        var id = identity(reader, exact, visibility.orElseThrow());
        var row = parts.keep(
                reader.workspaceId(),
                id,
                text,
                body.image().isEmpty(),
                excerpt,
                List.copyOf(dependencies),
                List.of(),
                () -> visibility.equals(reader.visibility(exact)));
        return record(read, new Reference(exact, row.id()), visibility, parts.decrypt(reader.workspaceId(), id, row));
    }

    @Override
    public Result open(Read read, Reference reference) {
        if (parts == null) return new Unread(Gap.UNAVAILABLE);
        try (var _ = fence.capture()) {
            if (read.saved() && !previous(read, reference.address()).equals(Optional.of(reference)))
                return new Unread(Gap.UNAVAILABLE);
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
        // A person can choose No AI after Hephaestus stored their words.
        var allowed = reader.permitted(body.read());
        if (allowed instanceof Gap refused) return new Unread(refused);
        var content = (Content) allowed;
        if (content.withheld()) {
            body = Body.of(content, content.gap(), body.image());
            if (!read.saved()) return keep(read, address, visibility, body, true);
        }
        if (!read.saved())
            index.recordRead(
                    workspace,
                    reference.object(),
                    read.referenceKind(),
                    read.cause(),
                    authority(read),
                    JSON.valueToTree(new Occurrence(reader.connectionId(), address)),
                    read.owner() == Owner.WORK ? reader.connectionId() : null);
        if (read.saving()) body.writers().forEach(CapturedReferences::writer);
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

    private record Occurrence(long connectionId, Address address) {}

    @Override
    public Matches follow(Read read, Follow asked) {
        var reader = read.reader();
        // A caller says "links" for the mentions that each tool records.
        var query = asked.relation().equals("links")
                ? new Follow(asked.root(), "mentions", asked.incoming(), asked.page())
                : asked;
        var kind = reader.kinds().get(query.root().kind());
        if (kind == null)
            return new Matches(List.of(), Optional.of(Gap.UNSUPPORTED), Optional.empty(), Optional.empty());

        if (!query.relation().equals("mentions") && !kind.relations().containsKey(query.relation()))
            return new Matches(List.of(), Optional.of(Gap.UNSUPPORTED), Optional.empty(), Optional.empty());
        if (read.saved()) {
            if (cases == null) throw new SecurityException();
            return cases.follow(read, query);
        }
        if (kind.localRelations().contains(query.relation())) return Matches.local(reader, reader.follow(query));
        return relations.follow(reader, query);
    }
}
