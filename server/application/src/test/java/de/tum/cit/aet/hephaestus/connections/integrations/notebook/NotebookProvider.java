package de.tum.cit.aet.hephaestus.connections.integrations.notebook;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionHandler.Absence;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionHandler.Performed;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.Act;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.Usage;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent.Target;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.Snapshot;
import de.tum.cit.aet.hephaestus.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.connections.integrations.notebook.Notebook.Visibility;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public record NotebookProvider(Map<String, Note> stored)
        implements Integration.Connect,
                Integration.Listen<String>,
                Integration.Read<Note, List<Note>, Visibility>,
                ItemParts<Visibility>,
                AccessRule<Visibility> {
    public static final URI ORIGIN = URI.create("https://notes.example");

    public record Message(String item, Optional<String> thread, String originalKey, Location location, String body)
            implements ActionHandler.EditTarget {}

    private static Message message(ActionInput input, Integration.State seen) {
        var address = input.address();
        var place = new Location(address.item(), address.thread().orElse("note"));
        return switch (input) {
            case ActionInput.Comment c ->
                new Message(
                        address.item(),
                        address.thread(),
                        "",
                        new Location(address.item(), c.place().orElse("note")),
                        c.text());
            case ActionInput.React r -> new Message(address.item(), address.thread(), "", r.message(), r.emoji());
            case ActionInput.Reply r -> new Message(address.item(), address.thread(), "", place, r.text());
            case ActionInput.Edit e ->
                new Message(address.item(), address.thread(), e.originalKey(), e.message(), e.text());
            case ActionInput.Resolve ignored -> new Message(address.item(), address.thread(), "", place, "");
            case ActionInput.Remove r -> new Message(address.item(), address.thread(), r.originalKey(), place, "");
            default -> throw new IllegalArgumentException("Unknown notebook action");
        };
    }

    public record Write(String key, Message message) {}

    public static final Requests.Read<Location, Optional<String>> TEXT = new Requests.Read<>("text");
    public static final Requests.Read<String, Optional<Location>> FIND = new Requests.Read<>("find");
    public static final Requests.Change<ActionInput.DirectMessage, Location> DIRECT = new Requests.Change<>("direct");
    public static final Requests.Change<Write, Location> COMMENT = new Requests.Change<>("comment");
    public static final Requests.Change<Write, Location> REPLY = new Requests.Change<>("reply");
    public static final Requests.Change<Write, Location> EDIT = new Requests.Change<>("edit");
    public static final Requests.Change<Write, Location> RESOLVE = new Requests.Change<>("resolve");
    public static final Requests.Change<Write, Location> REACT = new Requests.Change<>("react");
    public static final Requests.Change<Location, Boolean> REMOVE = new Requests.Change<>("remove");

    private record Post(Requests.Change<Write, Location> send) implements ActionHandler.Reversible<Message> {
        @Override
        public PerformResult perform(Action<Message, ActionClient> action) {
            return new Performed(List.of(action.client().send(send, new Write(action.key(), action.target()))));
        }

        @Override
        public FindResult find(Action<Message, ConnectionClient> action) {
            return action.client()
                    .send(FIND, action.key())
                    .<FindResult>map(location -> new Performed(List.of(location)))
                    .orElse(FindResult.Missing.ABSENT);
        }

        @Override
        public Optional<String> preview(ConnectionClient client, ActionInput.Address address, Location location) {
            return client.send(TEXT, location);
        }

        @Override
        public UndoResult undo(PerformedAction<Message, ActionClient> action) {
            var recorded = action.locations().getFirst();
            return action.client().send(REMOVE, recorded) ? UndoResult.UNDONE : UndoResult.UNKNOWN;
        }
    }

    private static final class Direct implements ActionHandler<ActionInput.DirectMessage> {
        @Override
        public PerformResult perform(Action<ActionInput.DirectMessage, ActionClient> action) {
            return new Performed(List.of(action.client().send(DIRECT, action.target())));
        }

        @Override
        public FindResult find(Action<ActionInput.DirectMessage, ConnectionClient> action) {
            return Failure.UNKNOWN;
        }
    }

    public Integration<Note, List<Note>, String, Visibility> integration() {
        var comment =
                new ActionHandler.ReversibleAction<>("comment", Message.class, Absence.INCONCLUSIVE, new Post(COMMENT));
        return new Integration<>(
                this,
                this,
                this,
                this,
                List.of(
                        Act.directMessage(
                                new ActionHandler.Irreversible<>(
                                        "direct", ActionInput.DirectMessage.class, Absence.INCONCLUSIVE, new Direct()),
                                Set.of(DIRECT)),
                        new Act<>(
                                Operation.COMMENT,
                                comment,
                                Set.of(COMMENT),
                                Set.of(REMOVE),
                                new Usage<>("Comment on one paragraph.", NotebookProvider::message)),
                        new Act<>(
                                Operation.REPLY,
                                new ActionHandler.Irreversible<>(
                                        "reply", Message.class, Absence.INCONCLUSIVE, new Post(REPLY)),
                                Set.of(REPLY),
                                Set.of(),
                                new Usage<>("Reply in this thread.", NotebookProvider::message)),
                        new Act<>(
                                Operation.EDIT,
                                new ActionHandler.Edit<>(
                                        "edit", Message.class, Absence.INCONCLUSIVE, new Post(EDIT), Set.of(comment)),
                                Set.of(EDIT),
                                Set.of(),
                                new Usage<>("Correct your own comment.", NotebookProvider::message)),
                        new Act<>(
                                Operation.RESOLVE,
                                new ActionHandler.Irreversible<>(
                                        "resolve", Message.class, Absence.INCONCLUSIVE, new Post(RESOLVE)),
                                Set.of(RESOLVE),
                                Set.of(),
                                new Usage<>("Resolve a thread after checking the note.", NotebookProvider::message)),
                        new Act<>(
                                Operation.REACT,
                                new ActionHandler.ReversibleAction<>(
                                        "react", Message.class, Absence.PROVES_NO_EFFECT, new Post(REACT)),
                                Set.of(REACT),
                                Set.of(REMOVE),
                                new Usage<>("React to one message.", NotebookProvider::message))));
    }

    @Override
    public String provider() {
        return "notebook";
    }

    @Override
    public Integration.Server inspect(ConnectionClient client) {
        return new Integration.Server(
                ORIGIN,
                Optional.of("1"),
                "bot",
                Set.of("notes"),
                Set.of(
                        Operation.COMMENT,
                        Operation.REPLY,
                        Operation.REACT,
                        Operation.RESOLVE,
                        Operation.EDIT,
                        Operation.DIRECT_MESSAGE));
    }

    @Override
    public Set<Requests.Read<?, ?>> reads() {
        return Set.of(FIND, TEXT, Notebook.SERVER, Notebook.LIST, Notebook.GET);
    }

    @Override
    public Set<Observation.Kind> reports() {
        return Set.of(Observation.Kind.OPENED, Observation.Kind.MESSAGE_ADDED);
    }

    @Override
    public List<Observation> translate(String verified) {
        boolean opened = verified.equals("opened");
        if (!opened && !verified.equals("objection")) throw new IllegalArgumentException("Unknown notebook event");
        return List.of(new Observation(
                opened ? Observation.Kind.OPENED : Observation.Kind.MESSAGE_ADDED,
                "7",
                "open",
                Optional.of(new ProviderVersion("v1")),
                Optional.empty(),
                opened ? Optional.empty() : Optional.of("question").map(MessageId::new),
                opened ? Optional.empty() : Optional.of("comment").map(MessageId::new),
                Observation.Actor.PERSON,
                Optional.of("author"),
                Optional.empty(),
                opened ? Observation.Address.SHARED : Observation.Address.REPLY_TO_US));
    }

    @Override
    public void sync(SyncRun<Note, List<Note>> run) {
        new ExampleNotes(stored, 1).sync().sync(run);
    }

    @Override
    public Visibility decide(Reader reader, Request request) {
        return new Visibility(
                reader.workspaceId(),
                reader.connectionId(),
                reader.accountId(),
                "author",
                reader.subjects().contains("author"));
    }

    @Override
    public Optional<Integration.State> current(ConnectionClient client, String item, Optional<String> thread) {
        return Optional.ofNullable(stored.get(item))
                .map(note -> new Integration.State(new ProviderVersion(note.revision()), "team", "latest", "open"));
    }

    @Override
    public Optional<ItemContent> get(ItemAccess<Visibility> access, String id) {
        return Optional.ofNullable(stored.get(id))
                .filter(note -> access.parameters().allowed()
                        && note.published()
                        && access.permitted().map(ids -> ids.contains(id)).orElse(true))
                .map(note -> new ItemContent(
                        id,
                        note.revision(),
                        List.of(new ItemContent.Part(
                                "paragraph",
                                ItemContent.Kind.TEXT,
                                note.text(),
                                note.text().startsWith("https://") ? List.of(URI.create(note.text())) : List.of()))));
    }

    @Override
    public List<ItemContent> list(ItemAccess<Visibility> access, int offset, int limit) {
        return stored.keySet().stream()
                .sorted()
                .flatMap(id -> get(access, id).stream())
                .skip(offset)
                .limit(limit)
                .toList();
    }

    @Override
    public long count(ItemAccess<Visibility> access) {
        return list(access, 0, stored.size()).size();
    }

    @Override
    public Optional<ItemContent> evidence(ItemAccess<Visibility> access, Snapshot snapshot) {
        return get(access, snapshot.item())
                .filter(item -> item.version().equals(snapshot.evidenceVersion())
                        && snapshot.eventId().isEmpty());
    }

    @Override
    public Optional<Target> parse(ItemAccess<Visibility> access, URI origin, URI uri) {
        if (!uri.getPath().matches("/[1-9][0-9]{0,17}")) return Optional.empty();
        return Optional.of(new Target(
                new Address(
                        "note",
                        uri.getPath().substring(1),
                        "body",
                        Optional.empty(),
                        Optional.ofNullable(uri.getQuery())),
                Optional.ofNullable(uri.getFragment())));
    }

    @Override
    public URI link(ItemAccess<Visibility> access, URI origin, Target target) {
        return origin.resolve("/" + target.address().item()
                + target.address().version().map(v -> "?" + v).orElse("")
                + target.place().map(p -> "#" + p).orElse(""));
    }

    @Override
    public Optional<String> locate(String place, ItemContent current) {
        return current.parts().stream()
                .map(ItemContent.Part::place)
                .filter(place::equals)
                .findFirst();
    }

    @Override
    public ItemParts<Visibility> parts() {
        return this;
    }

    @Override
    public Map<String, Kind> kinds() {
        return Map.of(
                "note",
                new Kind(
                        "document",
                        "Read the note before quoting it.",
                        "Filter by a substring of the note ID, for example 12.",
                        Map.of("body", "Read the note text by paragraph.", "book", "Read the notebook name."),
                        Map.of("mentions", "Follow references between notes.")));
    }

    @Override
    public Optional<String> visibility(ItemAccess<Visibility> access, Address address) {
        return get(access, address.item())
                .filter(item -> address.member().isEmpty())
                .map(item -> "published");
    }

    @Override
    public Optional<String> sharedPart(String kind) {
        return kind.equals("note") ? Optional.of("body") : Optional.empty();
    }

    @Override
    public boolean workspaceVisible(ItemAccess<Visibility> access, Address address) {
        return visibility(access, address).isPresent();
    }

    @Override
    public Answer open(ItemAccess<Visibility> access, Address address) {
        var item = part(get(access, address.item()).orElseThrow(), address.part());
        var writer = new PersonIdentity(
                1, Objects.requireNonNull(stored.get(address.item())).author(), null);
        return new Content(item, Set.of(writer), Optional.empty());
    }

    private ItemContent part(ItemContent item, String name) {
        if (!name.equals("book")) return item;
        var book = Objects.requireNonNull(stored.get(item.item())).book();
        return new ItemContent(
                item.item(),
                item.version(),
                List.of(new ItemContent.Part("book", ItemContent.Kind.TEXT, book, List.of())));
    }

    @Override
    public Matches find(List<ItemAccess<Visibility>> imports, Find find) {
        var items = stored.keySet().stream()
                .sorted()
                .flatMap(id -> imports.stream()
                        .filter(access -> get(access, id).isPresent())
                        .findFirst()
                        .map(access -> new Located(
                                access.parameters().connectionId(),
                                new Address(
                                        "note",
                                        id,
                                        "body",
                                        Optional.empty(),
                                        Optional.of(
                                                get(access, id).orElseThrow().version())),
                                Optional.empty()))
                        .stream())
                .filter(hit -> hit.address().item().contains(find.filter()))
                .skip(find.page().offset())
                .limit(find.page().limit() + 1L)
                .toList();
        var page = find.page();
        return new Matches(
                items.stream().limit(page.limit()).toList(),
                Optional.of(Gap.INCOMPLETE),
                next(page, items.size()),
                Optional.empty());
    }

    @Override
    public Candidates query(ItemAccess<Visibility> access, Query query) {
        var page = query.page();
        var name = query instanceof Search search ? search.root().part() : "body";
        var matches = list(access, 0, stored.size()).stream()
                .filter(item -> switch (query) {
                    case Find find -> item.item().contains(find.filter());
                    case Search search ->
                        item.item().equals(search.root().item())
                                && part(item, name).parts().getFirst().content().contains(search.text());
                    case Follow follow -> {
                        var root = get(access, follow.root().item()).orElseThrow();
                        yield follow.incoming() ? mentions(item, root) : mentions(root, item);
                    }
                })
                .skip(page.offset())
                .limit(page.limit() + 1L)
                .map(item -> new Address("note", item.item(), name, Optional.empty(), Optional.of(item.version())))
                .toList();
        var next = next(page, matches.size());
        var version = query instanceof Search search && next.isEmpty() && page.offset() == 0
                ? search.root().version()
                : Optional.<String>empty();
        return new Candidates(
                matches.stream().limit(page.limit()).toList(),
                version.isPresent() ? Optional.empty() : Optional.of(Gap.INCOMPLETE),
                next,
                version);
    }

    private static Optional<Page> next(Page page, int count) {
        return count > page.limit()
                ? Optional.of(new Page(page.offset() + page.limit(), page.limit()))
                : Optional.empty();
    }

    private static boolean mentions(ItemContent from, ItemContent to) {
        return from.parts().getFirst().content().contains("[" + to.item() + "]");
    }
}
