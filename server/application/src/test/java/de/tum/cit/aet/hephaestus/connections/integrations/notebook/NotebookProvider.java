package de.tum.cit.aet.hephaestus.connections.integrations.notebook;

import de.tum.cit.aet.hephaestus.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionHandler.Absence;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionHandler.Performed;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.Act;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent.Target;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.Snapshot;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.connections.integrations.notebook.Notebook.Visibility;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public record NotebookProvider(Map<String, Note> stored, NotebookTables tables)
        implements Integration.Connect,
                Integration.Listen<String>,
                Integration.Read<Note, List<Note>, Visibility>,
                AccessRule<Visibility> {
    public static final URI ORIGIN = URI.create("https://notes.example");

    public record Message(String originalKey, Location location, String body) implements ActionHandler.EditTarget {}

    public record Write(String key, Message message) {}

    public static final Requests.Read<String, Optional<Location>> FIND = new Requests.Read<>("find");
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
        public UndoResult undo(PerformedAction<Message, ActionClient> action) {
            var recorded = action.locations().getFirst();
            return action.client().send(REMOVE, recorded) ? UndoResult.UNDONE : UndoResult.UNKNOWN;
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
                        new Act<>(Operation.COMMENT, comment, Set.of(COMMENT), Set.of(REMOVE), false),
                        new Act<>(
                                Operation.REPLY,
                                new ActionHandler.Irreversible<>(
                                        "reply", Message.class, Absence.INCONCLUSIVE, new Post(REPLY)),
                                Set.of(REPLY),
                                Set.of(),
                                false),
                        new Act<>(
                                Operation.EDIT,
                                new ActionHandler.Edit<>(
                                        "edit", Message.class, Absence.INCONCLUSIVE, new Post(EDIT), comment),
                                Set.of(EDIT),
                                Set.of(),
                                false),
                        new Act<>(
                                Operation.RESOLVE,
                                new ActionHandler.Irreversible<>(
                                        "resolve", Message.class, Absence.INCONCLUSIVE, new Post(RESOLVE)),
                                Set.of(RESOLVE),
                                Set.of(),
                                false),
                        new Act<>(
                                Operation.REACT,
                                new ActionHandler.ReversibleAction<>(
                                        "react", Message.class, Absence.PROVES_NO_EFFECT, new Post(REACT)),
                                Set.of(REACT),
                                Set.of(REMOVE),
                                false)),
                tables);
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
                Set.of(Operation.COMMENT, Operation.REPLY, Operation.REACT, Operation.RESOLVE, Operation.EDIT));
    }

    @Override
    public Set<Requests.Read<?, ?>> reads() {
        return Set.of(FIND, Notebook.SERVER, Notebook.LIST, Notebook.GET);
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
                "n",
                "open",
                Optional.of("v1"),
                Optional.empty(),
                opened ? Optional.empty() : Optional.of("question"),
                opened ? Optional.empty() : Optional.of("comment"),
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
                .map(note -> new Integration.State(note.revision(), "team", "latest", "open"));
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
                        List.of(new ItemContent.Part("paragraph", ItemContent.Kind.TEXT, note.text(), List.of()))));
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
    public Optional<Target> parse(URI uri) {
        if (!uri.getPath().matches("/[a-z]+")) return Optional.empty();
        return Optional.of(new Target(
                uri.getPath().substring(1),
                Optional.ofNullable(uri.getQuery()),
                Optional.ofNullable(uri.getFragment())));
    }

    @Override
    public URI link(Target target) {
        return ORIGIN.resolve(
                "/" + target.item() + target.version().map(v -> "?" + v).orElse("")
                        + target.place().map(p -> "#" + p).orElse(""));
    }

    @Override
    public Optional<String> locate(String place, ItemContent current) {
        return current.parts().stream()
                .map(ItemContent.Part::place)
                .filter(place::equals)
                .findFirst();
    }
}
