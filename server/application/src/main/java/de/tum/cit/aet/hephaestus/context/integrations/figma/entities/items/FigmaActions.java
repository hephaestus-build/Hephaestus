package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import static de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileContent.required;
import static de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileContent.text;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Act;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Usage;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Comment;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Message;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Node;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Reaction;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;

final class FigmaActions implements ActionHandler.Reversible<FigmaActions.Destination> {
    private final BiFunction<Principal, String, Optional<String>> selectedFile;
    private final Operation operation;

    private FigmaActions(BiFunction<Principal, String, Optional<String>> selectedFile, Operation operation) {
        this.selectedFile = selectedFile;
        this.operation = operation;
    }

    record Destination(String item, Optional<String> thread, String version, String place, String body)
            implements ActionHandler.Target {}

    static List<Act<?>> declarations(BiFunction<Principal, String, Optional<String>> selectedFile) {
        return List.of(
                new FigmaActions(selectedFile, Operation.COMMENT)
                        .action(FigmaApi.COMMENT, FigmaApi.DELETE, "Pin feedback to the frame ID read from this file."),
                new FigmaActions(selectedFile, Operation.REPLY)
                        .action(
                                FigmaApi.REPLY,
                                FigmaApi.DELETE,
                                "Reply to the root comment. Correct earlier feedback in a reply."),
                new FigmaActions(selectedFile, Operation.REACT)
                        .action(
                                FigmaApi.REACT,
                                FigmaApi.UNREACT,
                                "React to a comment in the thread with a Figma emoji shortcode."));
    }

    private Act<Destination> action(Change<?, ?> write, Change<?, ?> undo, String instructions) {
        var binding = new ReversibleAction<>(
                operation.name().toLowerCase(Locale.ROOT), Destination.class, Absence.INCONCLUSIVE, this);
        return new Act<>(operation, binding, Set.of(write), Set.of(undo), new Usage<>(instructions, this::target));
    }

    private Destination target(ActionInput input, State seen) {
        String item = input.address().item();
        var thread = input.address().thread();
        return switch (input) {
            case ActionInput.Comment comment
            when thread.isEmpty() ->
                new Destination(
                        item,
                        thread,
                        seen.version().value(),
                        FigmaApi.nodeId(comment.place().orElseThrow()),
                        comment.text());
            case ActionInput.Reply reply ->
                new Destination(item, thread, seen.version().value(), FigmaApi.key(thread.orElseThrow()), reply.text());
            case ActionInput.React react
            when thread.isPresent() ->
                new Destination(
                        item,
                        thread,
                        seen.version().value(),
                        FigmaApi.key(react.message().object()),
                        react.emoji().equals("eyes") ? FigmaFileComments.ACKNOWLEDGEMENT : react.emoji());
            case ActionInput.Remove ignored ->
                new Destination(item, thread, seen.version().value(), "", "");
            default -> throw new IllegalArgumentException("Expected a Figma frame or comment");
        };
    }

    @Override
    public PerformResult perform(Action<Destination, ActionClient> action) {
        var target = action.target();
        var client = action.client();
        var file = selectedFile.apply(client.principal(), target.item());
        if (file.isEmpty()) return Failure.REFUSED;
        String key = file.orElseThrow();
        try {
            if (operation == Operation.COMMENT) {
                var node = FigmaFileContent.node(client, new Node(key, target.place(), target.version()))
                        .path("document");
                if (!"FRAME".equals(required(node, "type"))
                        || !node.path("visible").asBoolean(true)) return Failure.REFUSED;
            } else {
                var thread = FigmaFileComments.includingAcknowledgements(client, key)
                        .thread(target.thread().orElseThrow());
                var message = thread.get(target.place());
                if (message.isEmpty()) return Failure.REFUSED;
                if (operation == Operation.REACT) {
                    for (var reaction : message.orElseThrow().path("reactions")) {
                        if (target.body().equals(text(reaction, "emoji"))
                                && client.principal().account().equals(text(reaction.path("user"), "id")))
                            return Failure.REFUSED;
                    }
                    client.sendAtTransport(
                            FigmaApi.REACT,
                            permit -> new Reaction(new Message(key, target.place(), permit), target.body()));
                    return new Performed(List.of(new Location(target.place(), target.body())));
                }
            }
        } catch (FigmaApi.Failure failed) {
            return switch (failed.reason()) {
                case MISSING, REFUSED -> Failure.REFUSED;
                case TOO_LARGE, UNAVAILABLE -> Failure.UNKNOWN;
            };
        }
        var frame = operation == Operation.COMMENT ? Optional.of(target.place()) : Optional.<String>empty();
        try {
            var sent = client.sendAtTransport(
                    operation == Operation.COMMENT ? FigmaApi.COMMENT : FigmaApi.REPLY,
                    permit -> new Comment(key, frame, target.thread(), target.body(), permit));
            if (!key.equals(text(sent, "file_key"))
                    || !client.principal().account().equals(text(sent.path("user"), "id"))
                    || !target.thread().orElse("").equals(text(sent, "parent_id"))
                    || frame.filter(id -> !id.equals(text(sent.path("client_meta"), "node_id")))
                            .isPresent()) return Failure.UNKNOWN;
            return new Performed(List.of(new Location(required(sent, "id"), target.place())));
        } catch (FigmaApi.Failure failed) {
            return Failure.UNKNOWN;
        }
    }

    @Override
    public Optional<String> preview(ConnectionClient client, ActionInput.Address address, Location location) {
        if (operation != Operation.COMMENT || address.thread().isPresent()) return Optional.empty();
        return selectedFile
                .apply(client.principal(), address.item())
                .flatMap(key -> FigmaFileComments.read(client, key).get(location.object()))
                .filter(root -> text(root, "parent_id").isEmpty()
                        && text(root, "resolved_at").isEmpty())
                .filter(root -> client.principal().account().equals(text(root.path("user"), "id")))
                .filter(root -> location.place().equals(text(root.path("client_meta"), "node_id")))
                .map(root -> required(root, "message"));
    }

    @Override
    public FindResult find(Action<Destination, ConnectionClient> action) {
        // The API has no idempotency key. Identical words do not prove which delivery wrote them.
        return Failure.UNKNOWN;
    }

    @Override
    public UndoResult undo(PerformedAction<Destination, ActionClient> action) {
        var file = selectedFile.apply(
                action.client().principal(), action.original().target().item());
        if (file.isEmpty() || action.locations().size() != 1) return UndoResult.REFUSED;
        var location = action.locations().getFirst();
        String key = file.orElseThrow();
        try {
            if (operation == Operation.REACT)
                action.client()
                        .sendAtTransport(
                                FigmaApi.UNREACT,
                                permit -> new Reaction(new Message(key, location.object(), permit), location.place()));
            else
                action.client().sendAtTransport(FigmaApi.DELETE, permit -> new Message(key, location.object(), permit));
            return UndoResult.UNDONE;
        } catch (FigmaApi.Failure failed) {
            return switch (failed.reason()) {
                case REFUSED -> UndoResult.REFUSED;
                case MISSING -> shows(action.client(), key, location) ? UndoResult.UNKNOWN : UndoResult.UNDONE;
                case TOO_LARGE, UNAVAILABLE -> UndoResult.UNKNOWN;
            };
        }
    }

    /** Figma also answers 404 for a file that it does not show, so only the comments of the file prove a removal. */
    private boolean shows(ActionClient client, String key, Location location) {
        try {
            var message =
                    FigmaFileComments.includingAcknowledgements(client, key).get(location.object());
            if (operation != Operation.REACT || message.isEmpty()) return message.isPresent();
            for (var reaction : message.orElseThrow().path("reactions"))
                if (location.place().equals(text(reaction, "emoji"))
                        && client.principal().account().equals(text(reaction.path("user"), "id"))) return true;
            return false;
        } catch (FigmaApi.Failure _) {
            return true;
        }
    }
}
