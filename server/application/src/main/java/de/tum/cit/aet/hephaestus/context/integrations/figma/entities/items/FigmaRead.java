package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import static de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileContent.required;
import static de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileContent.text;
import static de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaSync.KIND;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ExpiredCredentialException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.PartRef;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.Snapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartList;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Failure;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaCatalog.File;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaCatalog.Listing;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaMembers;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileRepository.Access;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileRepository.Selected;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
record FigmaRead(
        FigmaFileRepository files,
        ConnectionClients clients,
        FigmaSync refresh,
        FigmaMembers members,
        FigmaFileSource pins)
        implements WorkRead<File, Listing, Access>, ItemParts<Access> {
    /** Beyond it the author of an old version stays unknown, and Hephaestus does not read that version. */
    private static final int MAX_HISTORY_PAGES = 20;

    @Override
    public FigmaFileSource permissions() {
        return pins;
    }

    @Override
    public ItemParts<Access> parts() {
        return this;
    }

    @Override
    public String schedule() {
        return refresh.schedule();
    }

    @Override
    public SyncRun.Coverage<File, Listing> coverage(Receiver receiver, String family) {
        return refresh.coverage(receiver, family);
    }

    @Override
    public void sync(SyncRun<File, Listing> run) {
        refresh.sync(run);
    }

    @Override
    public Map<String, Kind> kinds() {
        return Map.of(
                KIND,
                new Kind(
                        "design",
                        "A page, a frame, a section, a sticky note and a text are nodes. Open node without a key"
                                + " for each node of the file, or one node by its key for it and the nodes inside it."
                                + " Open a node as a picture to see it.",
                        "Find file names and folder IDs. Use folder: followed by an ID for one folder. "
                                + "Search the file for the text of nodes and comments.",
                        Map.of(
                                PartType.NODE,
                                Declared.text("One node with its words. The field type says what it is. A node is"
                                                + " inside the node around it.")
                                        .with(Location.Form.REGION, Location.Form.TEXT),
                                PartType.COMMENT,
                                Declared.text("A comment. A reply is inside the comment that starts its thread.")
                                        .own()
                                        .written()),
                        Map.of(),
                        List.of("Figma comments", "Text inside Figma files")));
    }

    @Override
    public Optional<String> visibility(ItemAccess<Access> access, Address address) {
        return files.item(access, address.item()).map(Selected::projection);
    }

    @Override
    public boolean workspaceVisible(ItemAccess<Access> access, Address address) {
        return files.item(access, address.item()).filter(Selected::shared).isPresent();
    }

    @Override
    public List<ItemContent> list(ItemAccess<Access> access, int offset, int limit) {
        return files.find(access, "", offset, limit).stream()
                .map(Selected::content)
                .toList();
    }

    @Override
    public long count(ItemAccess<Access> access) {
        return files.count(access);
    }

    @Override
    public Optional<ItemContent> get(ItemAccess<Access> access, String id) {
        return files.item(access, id).map(Selected::content);
    }

    @Override
    public Optional<ItemContent> evidence(ItemAccess<Access> access, Snapshot snapshot) {
        return get(access, snapshot.item()).filter(value -> value.version().equals(snapshot.evidenceVersion()));
    }

    @Override
    public Optional<ItemContent.Destination> destination(URI origin, URI link) {
        return FigmaFileLink.parse(link)
                .map(file -> new ItemContent.Destination(
                        file.key(), file.node().map(node -> new PartRef(PartType.NODE, node)), file.version()));
    }

    @Override
    public Optional<Address> parse(ItemAccess<Access> access, URI origin, URI link) {
        if (!FigmaApi.ORIGIN.equals(origin)) return Optional.empty();
        return FigmaFileLink.parse(link)
                .flatMap(parsed -> files.key(access, parsed.key()).map(file -> {
                    var item = Address.item(KIND, file.item());
                    var target = parsed.node()
                            .map(node -> item.part(PartType.NODE, node))
                            .orElse(item);
                    return parsed.version().map(target::at).orElse(target);
                }));
    }

    @Override
    public URI link(ItemAccess<Access> access, URI origin, Address target) {
        var file = files.item(access, target.item()).orElseThrow(SecurityException::new);
        var node = (target.is(PartType.NODE) ? target.partKey() : Optional.<String>empty()).filter(FigmaApi::isNodeId);
        return new FigmaFileLink(file.key(), node, target.is(PartType.NODE) ? target.version() : Optional.empty())
                .uri(file.editor());
    }

    @Override
    public Optional<Integration.State> current(ConnectionClient client, String item, Optional<String> thread) {
        var selected = files.shared(client.principal(), item);
        if (selected.isEmpty()) return Optional.empty();
        var file = selected.orElseThrow();
        try {
            var meta = client.send(FigmaApi.META, file.key()).path("file");
            var messages = FigmaFileComments.read(client, file.key());
            var discussion = thread.map(messages::thread).orElse(messages);
            String state = thread.map(root -> text(discussion.get(root).orElseThrow(), "resolved_at")
                                    .isEmpty()
                            ? "open"
                            : "resolved")
                    .orElse("file");
            if (!selected.equals(files.shared(client.principal(), item))) return Optional.empty();
            return Optional.of(new Integration.State(
                    new ProviderVersion(required(meta, "version")), file.projection(), discussion.revision(), state));
        } catch (Failure failed) {
            if (failed.reason() == FigmaApi.Reason.REFUSED || failed.reason() == FigmaApi.Reason.MISSING)
                return Optional.empty();
            throw failed;
        }
    }

    private ConnectionClient client(ItemAccess<Access> access) {
        var condition = access.parameters();
        return clients.open(new Receiver(condition.workspaceId(), condition.connectionId()));
    }

    private boolean stillAllowed(ItemAccess<Access> access, Selected file) {
        var reader = access.parameters().reader();
        return file.shared()
                || members.stillAllowed(
                        new Receiver(reader.workspaceId(), reader.connectionId()), reader.accountId(), file.key());
    }

    @Override
    public Answer open(ItemAccess<Access> access, Address address) {
        var selected = files.item(access, address.item());
        if (selected.isEmpty()) return Gap.REFUSED;
        var file = selected.orElseThrow();
        if (address.partType().isEmpty())
            return address.version()
                            .filter(version -> !version.equals(file.version()))
                            .isPresent()
                    ? Gap.UNAVAILABLE
                    : new Content(file.content(), Set.of(), Optional.empty());
        if (!stillAllowed(access, file)) return Gap.REFUSED;
        try {
            var client = client(access);
            return switch (address.partType().orElseThrow().common()) {
                case NODE -> {
                    if (address.partKey().isEmpty()) {
                        var nodes = nodes(client, file, address.version());
                        var listed = nodes.open(
                                address, Optional.of(nodes.parts().getFirst().version()));
                        yield by(access, client, file, listed);
                    }
                    String version = address.version()
                            .orElseGet(() -> required(
                                    client.send(FigmaApi.META, file.key()).path("file"), "version"));
                    var inside = FigmaFileContent.inside(
                            client,
                            new FigmaApi.Node(file.key(), address.partKey().orElseThrow(), version));
                    yield by(
                            access,
                            client,
                            file,
                            new Content(new ItemContent(file.item(), version, inside), Set.of(), Optional.empty()));
                }
                case COMMENT -> comments(access, client, file).open(address);
                case null, default -> Gap.UNSUPPORTED;
            };
        } catch (Failure | ProviderReply.ThrottleException failed) {
            if (address.partType().equals(Optional.of(PartType.COMMENT))) throwIfAway(failed);
            return failed instanceof Failure known ? FigmaFileContent.gap(known) : Gap.UNAVAILABLE;
        } catch (ExpiredCredentialException expired) {
            if (address.partType().equals(Optional.of(PartType.COMMENT))) throwIfAway(expired);
            throw expired;
        } catch (IllegalArgumentException invalid) {
            return Gap.UNSUPPORTED;
        }
    }

    /** The whole file at one version. A file with no visible page has no node to open. */
    private static PartList nodes(ConnectionClient client, Selected file, Optional<String> version) {
        var revision = new FigmaApi.Revision(file.key(), version.orElse(file.version()));
        var nodes = FigmaFileContent.nodes(client.send(FigmaApi.CONTENT, revision));
        if (nodes.parts().isEmpty()
                || !revision.version().equals(nodes.parts().getFirst().version()))
            throw new Failure(FigmaApi.Reason.UNAVAILABLE);
        return nodes;
    }

    /** Figma names who saved a version, and nobody for a node. So that person is the author of the whole version. */
    private Answer by(ItemAccess<Access> access, ConnectionClient client, Selected file, Answer answer) {
        if (!(answer instanceof Content opened)) return answer;
        var value = opened.value();
        return Content.by(savedBy(access, client, file, value.version()), value, opened.gap());
    }

    /** Each node of a version is by the person who saved it, also in a list. */
    private Candidates by(
            ItemAccess<Access> access, ConnectionClient client, Selected file, String version, Candidates found) {
        if (found.items().isEmpty()) return found;
        var authors = savedBy(access, client, file, version);
        var passages = new HashMap<Address, List<Set<PersonIdentity>>>();
        found.items().forEach(item -> passages.put(item, List.of(authors)));
        return found.matching(passages);
    }

    private Set<PersonIdentity> savedBy(
            ItemAccess<Access> access, ConnectionClient client, Selected file, String version) {
        var parameters = access.parameters();
        return files
                .savedBy(parameters.workspaceId(), parameters.connectionId(), file.item(), version)
                .or(() -> savedBy(client, file.key(), version))
                .map(subject -> new PersonIdentity(client.principal().server(), subject, null))
                .stream()
                .collect(Collectors.toSet());
    }

    private static Optional<String> savedBy(ConnectionClient client, String key, String version) {
        var current = client.send(FigmaApi.META, key).path("file");
        if (version.equals(text(current, "version"))
                && !text(current.path("last_touched_by"), "id").isBlank())
            return Optional.of(text(current.path("last_touched_by"), "id"));
        var before = Optional.<String>empty();
        for (int page = 0; page < MAX_HISTORY_PAGES; page++) {
            var history = client.send(FigmaApi.VERSIONS, new FigmaApi.Versions(key, before));
            var versions = history.path("versions");
            if (!versions.isArray()) throw new Failure(FigmaApi.Reason.UNAVAILABLE);
            for (var entry : versions) {
                if (version.equals(required(entry, "id")))
                    return Optional.of(text(entry.path("user"), "id")).filter(id -> !id.isBlank());
                before = Optional.of(required(entry, "id"));
            }
            if (versions.isEmpty()
                    || text(history.path("pagination"), "next_page").isEmpty()) return Optional.empty();
        }
        throw new Failure(FigmaApi.Reason.UNAVAILABLE);
    }

    private static PartList comments(ItemAccess<Access> access, ConnectionClient client, Selected file) {
        var all = access.parameters().request().purpose().equals("VIEW")
                ? FigmaFileComments.includingAcknowledgements(client, file.key())
                : FigmaFileComments.read(client, file.key());
        return all.parts(Address.item(KIND, file.item()));
    }

    @Override
    public Optional<Messages> messages(ItemAccess<Access> access, Address item) {
        var file = files.item(access, item.item()).orElse(null);
        if (file == null || !stillAllowed(access, file)) return Optional.empty();
        try {
            return Optional.of(
                    FigmaFileComments.read(client(access), file.key()).messages(file.item()));
        } catch (Failure | ProviderReply.ThrottleException | ExpiredCredentialException failed) {
            throwIfAway(failed);
            return Optional.empty();
        }
    }

    private static void throwIfAway(RuntimeException failed) {
        if (failed instanceof ProviderReply.ThrottleException limited)
            throw new ItemParts.AwayException(limited.until(), limited);
        if (failed instanceof ExpiredCredentialException) throw new ItemParts.AwayException(null, failed);
        if (failed instanceof Failure known && (known.reason() == FigmaApi.Reason.UNAVAILABLE || known.ofCredential()))
            throw new ItemParts.AwayException(null, known);
    }

    @Override
    public ImageRead image(ItemAccess<Access> access, Address address) {
        if (!address.is(PartType.NODE)
                || address.partKey().isEmpty()
                || address.version().isEmpty()) return Gap.UNSUPPORTED;
        var selected = files.item(access, address.item());
        if (selected.isEmpty() || !stillAllowed(access, selected.orElseThrow())) return Gap.REFUSED;
        var file = selected.orElseThrow();
        try {
            var node = new FigmaApi.Node(
                    file.key(),
                    address.partKey().orElseThrow(),
                    address.version().orElseThrow());
            var bytes = client(access).send(FigmaApi.IMAGE, node);
            return selected.equals(files.item(access, address.item())) ? new Image(bytes) : Gap.REFUSED;
        } catch (Failure failed) {
            return FigmaFileContent.gap(failed);
        } catch (ProviderReply.ThrottleException limited) {
            return Gap.UNAVAILABLE;
        } catch (IllegalArgumentException invalid) {
            return Gap.UNSUPPORTED;
        }
    }

    private static final int VERSION_PAGES = 5;

    /** Figma lists saved versions from the newest in pages. Beyond a few pages the list says that it is not complete. */
    @Override
    public Answer versions(ItemAccess<Access> access, Address item) {
        var selected = files.item(access, item.item());
        if (selected.isEmpty() || !stillAllowed(access, selected.orElseThrow())) return Gap.REFUSED;
        try {
            return versions(client(access), selected.orElseThrow());
        } catch (Failure failed) {
            return FigmaFileContent.gap(failed);
        } catch (ProviderReply.ThrottleException limited) {
            return Gap.UNAVAILABLE;
        }
    }

    static Content versions(ConnectionClient client, Selected file) {
        var saved = new ArrayList<ItemContent.Version>();
        var writers = new HashSet<PersonIdentity>();
        Optional<String> before = Optional.empty();
        boolean more = true;
        for (int page = 0; more && page < VERSION_PAGES; page++) {
            var response = client.send(FigmaApi.VERSIONS, new FigmaApi.Versions(file.key(), before));
            var versions = response.path("versions");
            if (!versions.isArray()) throw new Failure(FigmaApi.Reason.UNAVAILABLE);
            for (var version : versions) {
                String id = required(version, "id");
                String name = (text(version, "label") + " " + text(version, "description")).strip();
                var by = FigmaFileComments.written(client.principal().server(), version);
                if (by != null) writers.add(by.writer());
                saved.add(new ItemContent.Version(
                        id,
                        by == null ? null : by.time(),
                        by == null ? null : by.writer(),
                        by == null ? null : by.name(),
                        name.isEmpty() ? null : name));
                before = Optional.of(id);
            }
            more = !versions.isEmpty()
                    && !text(response.path("pagination"), "next_page").isEmpty();
        }
        return new Content(file.content().with(saved), writers, more ? Optional.of(Gap.INCOMPLETE) : Optional.empty());
    }

    @Override
    public Candidates query(ItemAccess<Access> access, Query query) {
        var page = query.page();
        if (query instanceof Find find) {
            var found = files.find(access, find.filter(), page.offset(), page.limit() + 1);
            var digest = new CanonicalDigest();
            var items = found.stream()
                    .map(file -> {
                        digest.add(file.item()).add(file.version());
                        return Address.item(KIND, file.item()).at(file.version());
                    })
                    .toList();
            boolean limited = !find.filter().isBlank() && !FigmaFileRepository.folder(find.filter());
            if (items.size() > page.limit())
                return new Candidates(
                        items.subList(0, page.limit()),
                        Optional.of(Gap.INCOMPLETE),
                        Optional.of(new Page(page.offset() + page.limit(), page.limit())),
                        Optional.empty());
            if (page.offset() > 0 || limited)
                return new Candidates(items, Optional.of(Gap.INCOMPLETE), Optional.empty(), Optional.empty());
            return new Candidates(items, Optional.empty(), Optional.empty(), Optional.of(digest.hex()));
        }
        var search = (Search) query;
        var root = search.root();
        var selected = files.item(access, root.item());
        if (selected.isEmpty() || !stillAllowed(access, selected.orElseThrow())) return Candidates.gap(Gap.REFUSED);
        var file = selected.orElseThrow();
        // A search of the item looks into its nodes. Comments change on their own and are named.
        var type = root.partType().orElse(PartType.NODE);
        var typed = root.partType().isPresent() ? root : root.parts(type);
        try {
            var client = client(access);
            return switch (type.common()) {
                case NODE -> {
                    if (root.partKey().isPresent()) {
                        if (!(open(access, root) instanceof Content content)) yield Candidates.gap(Gap.UNAVAILABLE);
                        // The root names one node. The nodes inside it are searched with it.
                        String version = content.value().version();
                        var inside = new PartList(content.value().parts(), Optional.empty())
                                .search(
                                        new Search(root.parts(type).at(version), search.text(), page),
                                        Optional.of(version));
                        yield by(access, client, file, version, inside);
                    }
                    var nodes = search.text().isEmpty()
                            ? outline(client, file, root.version())
                            : nodes(client, file, root.version());
                    String version = nodes.parts().getFirst().version();
                    var found = nodes.search(new Search(typed, search.text(), page), Optional.of(version));
                    yield by(access, client, file, version, found);
                }
                case COMMENT -> comments(access, client, file).search(search);
                case null, default -> Candidates.gap(Gap.UNSUPPORTED);
            };
        } catch (Failure failed) {
            return Candidates.gap(FigmaFileContent.gap(failed));
        } catch (ProviderReply.ThrottleException limited) {
            return Candidates.gap(Gap.UNAVAILABLE);
        } catch (IllegalArgumentException invalid) {
            return Candidates.gap(Gap.UNSUPPORTED);
        }
    }

    /** The pages and the nodes directly on them. Figma answers this without what is inside. */
    private static PartList outline(ConnectionClient client, Selected file, Optional<String> version) {
        var pages = version.map(asked -> client.send(FigmaApi.PAGES, new FigmaApi.Revision(file.key(), asked)))
                .orElseGet(() -> client.send(FigmaApi.FILE, file.key()));
        var nodes = FigmaFileContent.nodes(pages);
        if (nodes.parts().isEmpty()) throw new Failure(FigmaApi.Reason.UNAVAILABLE);
        return nodes;
    }
}
