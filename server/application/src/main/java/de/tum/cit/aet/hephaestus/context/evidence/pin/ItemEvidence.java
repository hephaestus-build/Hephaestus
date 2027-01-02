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
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.events.ItemHistory;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
@ConditionalOnServerRole
class ItemEvidence implements WorkReads {
    private static final JsonMapper JSON = EvidenceService.JSON;
    private final ItemReaders readers;
    private final ItemRelations relations;
    private final ItemHistory history;
    private final ArtifactIndex index;
    private final PersonDataCopyFence fence;
    private final @Nullable SharedParts parts;
    private final @Nullable ChangeInventory changesIndex;
    private final @Nullable CaseParts cases;

    ItemEvidence(
            ItemReaders readers,
            ItemRelations relations,
            ItemHistory history,
            ArtifactIndex index,
            PersonDataCopyFence fence,
            Clock clock,
            @Nullable EvidenceObjects objects) {
        this.readers = readers;
        this.relations = relations;
        this.history = history;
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
        if (changes.version().isEmpty()
                || !changes.is(PartType.CHANGED_FILE)
                || changes.partKey().isPresent()) throw new IllegalArgumentException();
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
        if (!root.is(PartType.CHANGED_FILE) || kind == null || !kind.common().equals("pull_request")) {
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

    /**
     * @param fieldAuthors the authors that the tool names for the fields, so a later read can ask them again
     * @param authors the same for each part
     */
    record Body(
            ItemContent content,
            Optional<Gap> gap,
            Optional<String> missing,
            List<PersonIdentity> writers,
            List<PersonIdentity> fieldAuthors,
            List<Named> authors,
            Optional<Image> image) {
        record Named(ItemContent.PartRef part, List<PersonIdentity> people) {}

        static Body of(Content content, Optional<Gap> gap, Optional<Image> image) {
            var authors = content.authors().entrySet().stream()
                    .map(named -> new Named(named.getKey(), sorted(named.getValue())))
                    .sorted(Comparator.comparing(
                                    (Named named) -> named.part().partType().wire())
                            .thenComparing(named -> named.part().partKey()))
                    .toList();
            return new Body(
                    content.value(),
                    gap,
                    gap.isEmpty() ? Optional.empty() : content.missing(),
                    sorted(content.writers()),
                    sorted(content.fieldAuthors()),
                    authors,
                    image);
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
                    Set.copyOf(fieldAuthors),
                    authors.stream().collect(Collectors.toMap(Named::part, named -> Set.copyOf(named.people()))),
                    false,
                    gap,
                    missing);
        }
    }

    static String identity(Authorized reader, Address address, String visibility) {
        return identity(reader, address, Form.CONTENT, visibility);
    }

    private static String identity(Authorized reader, Address address, Form form, String visibility) {
        return new CanonicalDigest()
                .add(reader.provider())
                .add(Long.toString(reader.workspaceId()))
                .add(Long.toString(reader.connectionId()))
                .add(JSON.writeValueAsString(stored(address, form)))
                .add(visibility)
                .hex();
    }

    /**
     * A stored read names its address and, beside the members of the address, the form that was read. So a picture
     * of a part and the words of the same part are two reads.
     */
    private static ObjectNode stored(Address address, Form form) {
        var node = (ObjectNode) JSON.valueToTree(address);
        if (form != Form.CONTENT) node.put("form", form.name());
        return node;
    }

    private static Reference reference(JsonNode row) {
        var address = (ObjectNode) row.required("address").deepCopy();
        var form = address.remove("form");
        return new Reference(
                JSON.treeToValue(address, Address.class),
                UUID.fromString(row.required("object").asString()),
                form == null ? Form.CONTENT : Form.valueOf(form.asString()));
    }

    private record Projection(UUID object, long connectionId, Reference reference, String identity) {
        static Projection of(JsonNode row) {
            return new Projection(
                    UUID.fromString(row.required("object").asString()),
                    row.required("connectionId").asLong(),
                    ItemEvidence.reference(row),
                    row.required("identity").asString());
        }
    }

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
            var part = Projection.of(row);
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
        var reference = part.reference();
        return reader.visibility(reference.address())
                .map(projection -> identity(reader, reference.address(), reference.form(), projection))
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
        return read(read, address, Form.CONTENT);
    }

    @Override
    public Result picture(Read read, Address address) {
        if (address.partKey().isEmpty()
                || address.field().isPresent()
                || address.location().isPresent()) return new Unread(Gap.UNSUPPORTED);
        return read(read, address, Form.PICTURE);
    }

    @Override
    public Result versions(Read read, Address item) {
        if (item.partType().isPresent() || item.field().isPresent()) return new Unread(Gap.UNSUPPORTED);
        return read(read, item, Form.VERSIONS);
    }

    private Result read(Read read, Address address, Form form) {
        if (read.saved())
            return previous(read, address, form)
                    .map(reference -> open(read, reference))
                    .orElse(new Unread(Gap.UNAVAILABLE));
        if (parts == null) return new Unread(Gap.UNAVAILABLE);
        var reader = read.reader();
        try (var _ = fence.capture()) {
            var visibility = reader.visibility(address);
            if (visibility.isEmpty()) return new Unread(Gap.REFUSED);
            if (address.version().isPresent()) {
                var known = index.version(reader.workspaceId(), identity(reader, address, form, visibility.get()));
                if (known.isPresent()) return stored(read, new Reference(address, known.get(), form), parts);
            }
            var answer = form == Form.VERSIONS ? reader.versions(address) : reader.open(address);
            if (answer instanceof Gap gap) return new Unread(gap);
            var content = (Content) answer;
            var exact = address.at(content.value().version());
            Optional<Image> image = Optional.empty();
            if (form == Form.PICTURE) {
                var fetched = reader.image(exact, content);
                if (fetched instanceof Gap refused) return new Unread(refused);
                var bytes = ((ItemParts.Image) fetched).bytes();
                if (bytes.length > ItemParts.MAX_IMAGE_BYTES) return new Unread(Gap.TOO_LARGE);
                image = EvidenceImage.decode(bytes);
                if (image.isEmpty()) return new Unread(Gap.UNSUPPORTED);
            }
            return keep(read, exact, form, visibility, Body.of(content, content.gap(), image), content.withheld());
        } catch (SecurityException denied) {
            return new Unread(Gap.REFUSED);
        }
    }

    private Result keep(Read read, Address exact, Form form, Optional<String> visibility, Body body, boolean excerpt) {
        if (parts == null) return new Unread(Gap.UNAVAILABLE);
        var reader = read.reader();
        var text = JSON.writeValueAsString(body);
        if (text.getBytes(StandardCharsets.UTF_8).length > ObjectKey.CAPACITY) return new Unread(Gap.TOO_LARGE);
        var dependencies = new TreeSet<String>();
        dependencies.add(SourceDependencies.connection(reader.workspaceId(), reader.connectionId(), reader.provider()));
        dependencies.add(SourceDependencies.item(reader.workspaceId(), Long.parseLong(exact.item())));
        body.writers().forEach(writer -> dependencies.add(SourceDependencies.writer(writer)));
        var id = identity(reader, exact, form, visibility.orElseThrow());
        var row = parts.keep(
                reader.workspaceId(),
                id,
                text,
                body.image().isEmpty(),
                excerpt,
                List.copyOf(dependencies),
                List.of(),
                () -> visibility.equals(reader.visibility(exact)));
        return record(
                read, new Reference(exact, row.id(), form), visibility, parts.decrypt(reader.workspaceId(), id, row));
    }

    @Override
    public Result open(Read read, Reference reference) {
        if (parts == null) return new Unread(Gap.UNAVAILABLE);
        try (var _ = fence.capture()) {
            if (read.saved()
                    && !previous(read, reference.address(), reference.form()).equals(Optional.of(reference)))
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
        var identity = identity(reader, address, reference.form(), visibility.get());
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
        // Without the part that was asked for, what it brings is no answer.
        if (address.partKey().isPresent()
                && !content.value().parts().isEmpty()
                && !content.value()
                        .parts()
                        .getFirst()
                        .ref()
                        .equals(body.content().parts().getFirst().ref())) return new Unread(Gap.REFUSED);
        if (content.withheld()) {
            body = Body.of(content, content.gap(), body.image());
            if (!read.saved()) return keep(read, address, reference.form(), visibility, body, true);
        }
        if (!read.saved())
            index.recordRead(
                    workspace,
                    reference.object(),
                    read.referenceKind(),
                    read.cause(),
                    authority(read),
                    occurrence(reader.connectionId(), reference),
                    read.owner() == Owner.WORK ? reader.connectionId() : null);
        if (read.saving()) body.writers().forEach(CapturedReferences::writer);
        return new Opened(reference, body.content(), body.gap(), body.missing(), body.image(), body.writers());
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
                .map(ItemEvidence::reference)
                .toList();
    }

    @Override
    public Optional<Reference> previous(Read read, Address address) {
        return previous(read, address, Form.CONTENT);
    }

    private Optional<Reference> previous(Read read, Address address, Form form) {
        var prior = index.previous(read.reader().workspaceId(), authority(read), stored(address, form))
                .map(ItemEvidence::reference);
        if (prior.isEmpty()) return Optional.empty();
        var original = prior.get().address();
        if (!read.reader().covers(original)
                || (address.version().isPresent() && !address.itemVersion().equals(original.itemVersion())))
            throw new SecurityException();
        return prior;
    }

    @Override
    public List<Reference> references(Read read) {
        return recorded(read).stream()
                .filter(ref -> read.reader().covers(ref.address()))
                .toList();
    }

    private static JsonNode occurrence(long connectionId, Reference reference) {
        var node = JSON.createObjectNode();
        node.put("connectionId", connectionId);
        node.set("address", stored(reference.address(), reference.form()));
        return node;
    }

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
        return relations.follow(reader, query);
    }

    @Override
    public Past history(Read read, History query) {
        // A saved Case keeps what was opened. No event is opened.
        if (read.saved()) return new Unread(Gap.UNAVAILABLE);
        var reader = read.reader();
        var root = query.root();
        var before = reader.visibility(root);
        if (before.isEmpty()) return new Unread(Gap.REFUSED);
        var recorded = history.find(
                reader.workspaceId(),
                reader.connectionId(),
                root,
                query.after().orElse(null),
                query.before().orElse(null));
        if (recorded.isEmpty()) return new Unread(Gap.UNAVAILABLE);
        var events = recorded.get().events();
        var refusing = reader.refusing(
                events.stream().flatMap(event -> event.people().stream()).collect(Collectors.toSet()));
        var open = new HashMap<Address, Boolean>();
        var shown = events.stream()
                .filter(event -> Collections.disjoint(event.people(), refusing))
                .filter(event -> event.names().stream()
                        .allMatch(named -> open.computeIfAbsent(named, address -> covers(reader, address))))
                .toList();
        if (!before.equals(reader.visibility(root))) return new Unread(Gap.REFUSED);
        var page = query.page();
        int end = page.offset() + page.limit();
        return new Events(
                shown.stream().skip(page.offset()).limit(page.limit()).toList(),
                recorded.get().since(),
                end < shown.size() ? Optional.of(new Page(end, page.limit())) : Optional.empty());
    }

    private static boolean covers(Authorized reader, Address address) {
        try {
            return reader.covers(address);
        } catch (SecurityException denied) {
            return false;
        }
    }
}
