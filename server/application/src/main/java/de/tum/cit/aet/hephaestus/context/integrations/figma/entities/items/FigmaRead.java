package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import static de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileContent.required;
import static de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileContent.text;
import static de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaSync.KIND;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ExpiredCredentialException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Target;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.Snapshot;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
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
                        "Open frame for text and components. Open image with the same node ID and version for its picture.",
                        "Find file names and folder IDs. Use folder: followed by an ID for one folder. "
                                + "Open the file to search frame text and comments.",
                        Map.of(
                                "metadata",
                                "File name and the latest version seen in Work.",
                                "content",
                                "Frames and text in reading order. Open image at the frame ID for a picture.",
                                "pages",
                                "Pages and top-level frames or sections. Use the node ID to open a subtree.",
                                "frame",
                                "A node and its contents.",
                                "image",
                                "A picture of one frame or section by node ID.",
                                "comments",
                                "All comments or one thread by its root comment ID.",
                                "versions",
                                "Versions with their IDs and dates. Use the last ID as member for earlier versions."),
                        Map.of(
                                "frames",
                                "Frames and sections on a page.",
                                "image",
                                "Picture of this frame.",
                                "threads",
                                "Threads pinned to this node."),
                        Set.of("comments", "versions"),
                        Set.of("comments", "versions"),
                        Set.of("frames", "image", "threads"),
                        List.of("Figma comments", "Text inside Figma frames")));
    }

    @Override
    public Optional<String> sharedPart(String kind) {
        return KIND.equals(kind) ? Optional.of("pages") : Optional.empty();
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
                .map(Selected::title)
                .toList();
    }

    @Override
    public long count(ItemAccess<Access> access) {
        return files.count(access);
    }

    @Override
    public Optional<ItemContent> get(ItemAccess<Access> access, String id) {
        return files.item(access, id).map(Selected::title);
    }

    @Override
    public Optional<ItemContent> evidence(ItemAccess<Access> access, Snapshot snapshot) {
        var address =
                new Address(KIND, snapshot.item(), "pages", Optional.empty(), Optional.of(snapshot.evidenceVersion()));
        return open(access, address) instanceof Content content ? Optional.of(content.value()) : Optional.empty();
    }

    @Override
    public Optional<ItemContent.Destination> destination(URI origin, URI link) {
        return FigmaFileLink.parse(link)
                .map(file -> new ItemContent.Destination(
                        file.key(),
                        file.node().isPresent() ? "frame" : "pages",
                        file.node(),
                        file.node(),
                        file.version()));
    }

    @Override
    public Optional<Target> parse(ItemAccess<Access> access, URI origin, URI link) {
        if (!FigmaApi.ORIGIN.equals(origin)) return Optional.empty();
        return FigmaFileLink.parse(link)
                .flatMap(parsed -> files.key(access, parsed.key())
                        .map(file -> new Target(
                                new Address(
                                        KIND,
                                        file.item(),
                                        parsed.node().isPresent() ? "frame" : "pages",
                                        parsed.node(),
                                        parsed.version()),
                                parsed.node())));
    }

    @Override
    public URI link(ItemAccess<Access> access, URI origin, Target target) {
        var file = files.item(access, target.address().item()).orElseThrow(SecurityException::new);
        var node = Set.of("frame", "image").contains(target.address().part())
                ? target.address().member()
                : Optional.<String>empty();
        return new FigmaFileLink(file.key(), node, target.address().version()).uri(file.editor());
    }

    @Override
    public Optional<String> locate(String place, ItemContent current) {
        return current.parts().stream()
                .map(ItemContent.Part::place)
                .filter(place::equals)
                .findFirst();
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
        if (address.part().equals("metadata")) {
            if (address.member().isPresent()) return Gap.UNSUPPORTED;
            return address.version()
                            .filter(version -> !version.equals(file.version()))
                            .isPresent()
                    ? Gap.UNAVAILABLE
                    : new Content(file.title(), Set.of(), Optional.empty());
        }
        if (!stillAllowed(access, file)) return Gap.REFUSED;
        try {
            var client = client(access);
            var result = switch (address.part()) {
                case "content" -> {
                    if (address.member().isPresent()) yield Gap.UNSUPPORTED;
                    var revision =
                            new FigmaApi.Revision(file.key(), address.version().orElse(file.version()));
                    var content = FigmaFileContent.content(file.item(), client.send(FigmaApi.CONTENT, revision));
                    if (!revision.version().equals(content.version())) yield Gap.UNAVAILABLE;
                    yield by(access, client, file, content);
                }
                case "pages" -> {
                    if (address.member().isPresent()) yield Gap.UNSUPPORTED;
                    var pages = address.version()
                            .map(version -> client.send(FigmaApi.PAGES, new FigmaApi.Revision(file.key(), version)))
                            .orElseGet(() -> client.send(FigmaApi.FILE, file.key()));
                    yield by(access, client, file, FigmaFileContent.pages(file.item(), pages));
                }
                case "frame", "image" -> {
                    if (address.member().isEmpty()) yield Gap.UNSUPPORTED;
                    String version = address.version()
                            .orElseGet(() -> required(
                                    client.send(FigmaApi.META, file.key()).path("file"), "version"));
                    var node = new FigmaApi.Node(file.key(), address.member().orElseThrow(), version);
                    var frame = FigmaFileContent.frame(
                            client, file.item(), node, address.part().equals("image"));
                    yield by(access, client, file, frame.value());
                }
                case "comments" -> {
                    var all = access.parameters().request().purpose().equals("VIEW")
                            ? FigmaFileComments.includingAcknowledgements(client, file.key())
                            : FigmaFileComments.read(client, file.key());
                    yield address.member()
                            .map(member -> all.discussion(file.item(), member))
                            .orElseGet(() -> all.content(file.item()));
                }
                case "versions" -> versions(client, file, address.member());
                default -> Gap.UNSUPPORTED;
            };
            if (result instanceof Content content
                    && address.version()
                            .filter(v -> !v.equals(content.value().version()))
                            .isPresent()) return Gap.UNAVAILABLE;
            return result;
        } catch (Failure | ProviderReply.ThrottleException failed) {
            if (address.part().equals("comments")) throwIfAway(failed);
            return failed instanceof Failure known ? FigmaFileContent.gap(known) : Gap.UNAVAILABLE;
        } catch (ExpiredCredentialException expired) {
            if (address.part().equals("comments")) throwIfAway(expired);
            throw expired;
        } catch (IllegalArgumentException invalid) {
            return Gap.UNSUPPORTED;
        }
    }

    /** Figma names who saved a version, and nobody for a frame. So that person is the author of the whole version. */
    private Content by(ItemAccess<Access> access, ConnectionClient client, Selected file, ItemContent content) {
        var parameters = access.parameters();
        var author = files.savedBy(parameters.workspaceId(), parameters.connectionId(), file.item(), content.version())
                .or(() -> savedBy(client, file.key(), content.version()))
                .map(subject -> new PersonIdentity(client.principal().server(), subject, null));
        return Content.by(author.stream().collect(Collectors.toSet()), content, Optional.empty());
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

    @Override
    public Optional<String> discussionPart(String kind) {
        return Optional.of("comments");
    }

    @Override
    public Optional<Messages> discussion(ItemAccess<Access> access, Address address) {
        var file = files.item(access, address.item()).orElse(null);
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
        if (!address.part().equals("image")
                || address.member().isEmpty()
                || address.version().isEmpty()) return Gap.UNSUPPORTED;
        var selected = files.item(access, address.item());
        if (selected.isEmpty() || !stillAllowed(access, selected.orElseThrow())) return Gap.REFUSED;
        var file = selected.orElseThrow();
        try {
            var node = new FigmaApi.Node(
                    file.key(),
                    address.member().orElseThrow(),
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

    static Content versions(ConnectionClient client, Selected file, Optional<String> before) {
        var response = client.send(FigmaApi.VERSIONS, new FigmaApi.Versions(file.key(), before));
        var versions = response.path("versions");
        if (!versions.isArray()) throw new Failure(FigmaApi.Reason.UNAVAILABLE);
        var parts = new ArrayList<ItemContent.Part>();
        for (var version : versions) {
            String id = required(version, "id");
            String description = (text(version, "label") + " " + text(version, "description")).strip();
            parts.add(new ItemContent.Part(
                    id,
                    ItemContent.Kind.TEXT,
                    description.isEmpty() ? "Version " + id : description,
                    List.of(),
                    FigmaFileComments.byline(client.principal().server(), version, id)));
        }
        var content = new ItemContent(file.item(), CanonicalDigest.sha256Hex(versions.toString()), parts);
        return new Content(
                content,
                Set.of(),
                text(response.path("pagination"), "next_page").isEmpty()
                        ? Optional.empty()
                        : Optional.of(Gap.INCOMPLETE));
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
                        return new Address(KIND, file.item(), "pages", Optional.empty(), Optional.of(file.version()));
                    })
                    .toList();
            boolean limited = !find.filter().isBlank() && !FigmaFileRepository.folder(find.filter());
            return candidates(items, page, digest.hex(), limited ? Optional.of(Gap.INCOMPLETE) : Optional.empty());
        }
        var root = query instanceof Search search ? search.root() : ((Follow) query).root();
        if (query instanceof Follow follow
                && (follow.incoming()
                        || !Objects.requireNonNull(kinds().get(KIND))
                                .relations()
                                .containsKey(follow.relation()))) return gap(Gap.UNSUPPORTED);
        if (query instanceof Follow follow && follow.relation().equals("threads")) return threads(access, follow);
        var answer = open(access, root);
        if (!(answer instanceof Content content)) return gap((Gap) answer);
        var result = content.value();
        if (query instanceof Follow follow && follow.relation().equals("image")) {
            if (!root.part().equals("frame") || root.member().isEmpty()) return gap(Gap.UNSUPPORTED);
            var image = new Address(KIND, root.item(), "image", root.member(), Optional.of(result.version()));
            return candidates(page.offset() == 0 ? List.of(image) : List.of(), page, result.version(), content.gap());
        }
        // Comments and versions are searched as one part, so one result can stand for several passages.
        var items = new LinkedHashMap<Address, List<Set<PersonIdentity>>>();
        for (var part : result.parts()) {
            if (part.kind() == ItemContent.Kind.IMAGE) continue;
            var frame =
                    new Address(KIND, root.item(), "frame", Optional.of(part.place()), Optional.of(result.version()));
            if (query instanceof Search search) {
                if (!part.content()
                        .toLowerCase(Locale.ROOT)
                        .contains(search.text().toLowerCase(Locale.ROOT))) continue;
                boolean node = root.part().equals("frame") && part.place().matches("[0-9]{1,20}:[0-9]{1,20}");
                items.computeIfAbsent(node ? frame : root.at(result.version()), _ -> new ArrayList<>())
                        .add(content.authorsOf(part.place()));
            } else if (part.kind() == ItemContent.Kind.FRAME && !root.member().equals(Optional.of(part.place()))) {
                items.putIfAbsent(frame, List.of());
            }
        }
        var found =
                candidates(items.keySet().stream().skip(page.offset()).toList(), page, result.version(), content.gap());
        return query instanceof Search ? found.matching(items) : found;
    }

    private Candidates threads(ItemAccess<Access> access, Follow follow) {
        var root = follow.root();
        var file = files.item(access, root.item());
        if (file.isEmpty() || !stillAllowed(access, file.orElseThrow())) return gap(Gap.REFUSED);
        try {
            var comments =
                    FigmaFileComments.read(client(access), file.orElseThrow().key());
            var items = comments.messages().stream()
                    .filter(message -> text(message, "parent_id").isEmpty())
                    .filter(message -> root.member()
                            .filter(id -> !id.equals(text(message.path("client_meta"), "node_id")))
                            .isEmpty())
                    .map(message -> new Address(
                            KIND, root.item(), "comments", Optional.of(required(message, "id")), Optional.empty()))
                    .skip(follow.page().offset())
                    .toList();
            return candidates(
                    items,
                    follow.page(),
                    comments.revision(),
                    root.version().isPresent() ? Optional.of(Gap.INCOMPLETE) : Optional.empty());
        } catch (Failure failed) {
            return gap(FigmaFileContent.gap(failed));
        } catch (ProviderReply.ThrottleException limited) {
            return gap(Gap.UNAVAILABLE);
        }
    }

    private static Candidates gap(Gap gap) {
        return new Candidates(List.of(), Optional.of(gap), Optional.empty(), Optional.empty());
    }

    private static Candidates candidates(List<Address> items, Page page, String revision, Optional<Gap> gap) {
        if (items.size() > page.limit())
            return new Candidates(
                    items.subList(0, page.limit()),
                    Optional.of(Gap.INCOMPLETE),
                    Optional.of(new Page(page.offset() + page.limit(), page.limit())),
                    Optional.empty());
        if (page.offset() > 0 || gap.isPresent())
            return new Candidates(items, Optional.of(gap.orElse(Gap.INCOMPLETE)), Optional.empty(), Optional.empty());
        return new Candidates(items, Optional.empty(), Optional.empty(), Optional.of(revision));
    }
}
