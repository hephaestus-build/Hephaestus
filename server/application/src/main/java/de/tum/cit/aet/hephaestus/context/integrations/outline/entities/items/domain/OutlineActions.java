package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain;

import static de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.COMMENT;
import static de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.CREATE;
import static de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.DELETE;
import static de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.DOCUMENT;
import static de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.REACT;
import static de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.RESOLVE;
import static de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.UNREACT;
import static de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.UNRESOLVE;
import static de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.UPDATE;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Absence;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Edit;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.EditTarget;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Irreversible;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Performed;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Reversible;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.ReversibleAction;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Target;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Act;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Usage;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ReadClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.Anchor;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.Comment;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.Create;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.Delete;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.Reaction;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests.Update;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class OutlineActions {
    private static final String DISCLOSURE = "This comment is AI-generated and can be inaccurate.";
    private static final Map<String, String> EMOJI =
            Map.of("thumbsup", "👍", "thumbsdown", "👎", "tada", "🎉", "heart", "❤️", "rocket", "🚀", "eyes", "👀");
    private final OutlineConversation conversation;

    public List<Act<?>> declarations() {
        var reply = new ReversibleAction<>("reply", Post.class, Absence.INCONCLUSIVE, new Comments(true));
        var comment = new ReversibleAction<>("comment", Post.class, Absence.INCONCLUSIVE, new Comments(false));
        return List.of(
                new Act<>(
                        Operation.REPLY,
                        reply,
                        Set.of(CREATE),
                        Set.of(DELETE),
                        new Usage<>(
                                "Answer under the first comment of the thread. Include a link to the document.",
                                (input, state) -> Post.from(input))),
                new Act<>(
                        Operation.COMMENT,
                        comment,
                        Set.of(CREATE),
                        Set.of(DELETE),
                        new Usage<>(
                                "Quote a passage that occurs once in this revision to start a comment there.",
                                (input, state) -> Post.from(input))),
                new Act<>(
                        Operation.EDIT,
                        new Edit<>(
                                "edit",
                                Correction.class,
                                Absence.INCONCLUSIVE,
                                new Corrections(),
                                Set.of(reply, comment)),
                        Set.of(UPDATE),
                        Set.of(),
                        new Usage<>(
                                "Correct a comment or reply that Hephaestus wrote. Keep the link to the document.",
                                (input, state) -> new Correction((ActionInput.Edit) input))),
                new Act<>(
                        Operation.REACT,
                        new ReversibleAction<>("react", Mark.class, Absence.INCONCLUSIVE, new Reactions()),
                        Set.of(REACT),
                        Set.of(UNREACT),
                        new Usage<>(
                                "React to one comment with thumbsup, thumbsdown, tada, heart, rocket or eyes.",
                                (input, state) -> Mark.from(input))),
                resolution(true),
                resolution(false));
    }

    private Act<ActionInput.Address> resolution(boolean resolve) {
        return new Act<>(
                resolve ? Operation.RESOLVE : Operation.REOPEN,
                new Irreversible<>(
                        resolve ? "resolve" : "reopen",
                        ActionInput.Address.class,
                        Absence.INCONCLUSIVE,
                        new Resolution(resolve)),
                Set.of(resolve ? RESOLVE : UNRESOLVE),
                Set.of(),
                new Usage<>(
                        resolve
                                ? "Resolve a thread that Hephaestus started when the question has been answered."
                                : "Reopen a thread that Hephaestus started when a question remains.",
                        (input, state) -> input.address()));
    }

    public record Post(String item, Optional<String> thread, Optional<String> passage, String text) implements Target {
        static Post from(ActionInput input) {
            var address = input.address();
            return switch (input) {
                case ActionInput.Comment c -> new Post(address.item(), address.thread(), c.place(), c.text());
                case ActionInput.Reply r -> new Post(address.item(), address.thread(), Optional.empty(), r.text());
                case ActionInput.Remove ignored -> new Post(address.item(), address.thread(), Optional.empty(), "");
                default -> throw new IllegalArgumentException("Expected a comment or reply");
            };
        }

        @Override
        public String toString() {
            return "Post[redacted]";
        }
    }

    public record Correction(String item, Optional<String> thread, String originalKey, Location location, String text)
            implements EditTarget {
        Correction(ActionInput.Edit input) {
            this(input.address().item(), input.address().thread(), input.originalKey(), input.message(), input.text());
        }

        @Override
        public String toString() {
            return "Correction[redacted]";
        }
    }

    public record Mark(String item, Optional<String> thread, Optional<Location> message) implements Target {
        static Mark from(ActionInput input) {
            var address = input.address();
            if (input instanceof ActionInput.Remove)
                return new Mark(address.item(), address.thread(), Optional.empty());
            var react = (ActionInput.React) input;
            var emoji = EMOJI.get(react.emoji());
            if (emoji == null) throw new IllegalArgumentException("Unknown Outline reaction");
            return new Mark(
                    address.item(),
                    address.thread(),
                    Optional.of(new Location(react.message().object(), emoji)));
        }
    }

    static List<String> paragraphs(String text) {
        var lines = new ArrayList<>(
                text.lines().map(String::strip).filter(line -> !line.isEmpty()).toList());
        if (lines.isEmpty() || text.length() > 32000) throw new IllegalArgumentException("Invalid Outline comment");
        lines.add(DISCLOSURE);
        return List.copyOf(lines);
    }

    private Optional<Comment> read(ReadClient client, Target target, UUID id) {
        return conversation
                .document(client, target.item())
                .flatMap(document ->
                        client.send(COMMENT, id).filter(row -> row.documentId().equals(document.toString())));
    }

    private static boolean inThread(Comment row, Target target) {
        return target.thread()
                .filter(Objects.requireNonNullElse(row.parentCommentId(), row.id())::equals)
                .isPresent();
    }

    private Optional<Comment> own(ReadClient client, Target target, UUID id) {
        return read(client, target, id)
                .filter(row -> client.principal().account().equals(row.createdById())
                        && target.thread().equals(Optional.ofNullable(row.parentCommentId())));
    }

    private static Location location(Comment comment) {
        return new Location(comment.id(), comment.documentId());
    }

    private static Performed done(Location location) {
        return new Performed(List.of(location));
    }

    private static UUID commentId(String marker) {
        return UUID.nameUUIDFromBytes(marker.getBytes(StandardCharsets.UTF_8));
    }

    @RequiredArgsConstructor
    private final class Comments implements Reversible<Post> {
        private final boolean reply;

        @Override
        public PerformResult perform(Action<Post, ActionClient> action) {
            var client = action.client();
            var post = action.target();
            var document = conversation.document(client, post.item());
            if (document.isEmpty()
                    || post.thread().isPresent() != reply
                    || post.passage().isPresent() == reply) return Failure.REFUSED;
            var parent = post.thread().map(UUID::fromString);
            if (parent.isPresent()
                    && read(client, post, parent.get())
                            .filter(c -> c.parentCommentId() == null && !c.resolved())
                            .isEmpty()) return Failure.REFUSED;
            var anchor = post.passage()
                    .flatMap(quote -> client.send(DOCUMENT, document.get())
                            .flatMap(row -> OutlinePassage.locate(row.text(), quote)))
                    .map(p -> new Anchor(p.text(), p.prefix(), p.suffix()));
            if (!reply && anchor.isEmpty()) return Failure.REFUSED;
            var id = commentId(action.marker());
            if (!client.send(CREATE, new Create(id, document.get(), parent, anchor, paragraphs(post.text()))))
                return Failure.REFUSED;
            return verify(client, post, id);
        }

        private PerformResult verify(ReadClient client, Post post, UUID id) {
            return own(client, post, id)
                    .filter(row -> post.text().isEmpty()
                            || (String.join("\n", paragraphs(post.text())).equals(row.text())
                                    && post.passage().equals(Optional.ofNullable(row.anchorText()))))
                    .<PerformResult>map(row -> done(location(row)))
                    .orElse(Failure.UNKNOWN);
        }

        @Override
        public FindResult find(Action<Post, ConnectionClient> action) {
            return (FindResult) verify(action.client(), action.target(), commentId(action.marker()));
        }

        @Override
        public Optional<String> preview(ConnectionClient client, ActionInput.Address address, Location location) {
            return own(client, address, UUID.fromString(location.object()))
                    .filter(row -> location.equals(location(row)))
                    .map(Comment::text)
                    .map(text -> text.endsWith("\n" + DISCLOSURE)
                            ? text.substring(0, text.length() - DISCLOSURE.length() - 1)
                            : text);
        }

        @Override
        public UndoResult undo(PerformedAction<Post, ActionClient> action) {
            var id = commentId(action.original().marker());
            if (action.client().send(COMMENT, id).isEmpty()) return UndoResult.UNDONE;
            var row = own(action.client(), action.original().target(), id);
            if (row.isEmpty() || !action.locations().equals(List.of(location(row.get())))) return UndoResult.REFUSED;
            if (!action.client().send(DELETE, new Delete(id, reply))) return UndoResult.REFUSED;
            return action.client().send(COMMENT, id).isEmpty() ? UndoResult.UNDONE : UndoResult.UNKNOWN;
        }
    }

    private final class Corrections implements ActionHandler<Correction> {
        @Override
        public PerformResult perform(Action<Correction, ActionClient> action) {
            var target = action.target();
            var id = UUID.fromString(target.location().object());
            if (own(action.client(), target, id)
                    .filter(row -> target.location().equals(location(row)))
                    .isEmpty()) return Failure.REFUSED;
            if (!action.client().send(UPDATE, new Update(id, paragraphs(target.text())))) return Failure.REFUSED;
            return verify(action.client(), target);
        }

        private PerformResult verify(ReadClient client, Correction target) {
            return own(client, target, UUID.fromString(target.location().object()))
                    .filter(row -> target.location().equals(location(row))
                            && String.join("\n", paragraphs(target.text())).equals(row.text()))
                    .<PerformResult>map(row -> done(location(row)))
                    .orElse(Failure.UNKNOWN);
        }

        @Override
        public FindResult find(Action<Correction, ConnectionClient> action) {
            return (FindResult) verify(action.client(), action.target());
        }
    }

    private final class Reactions implements Reversible<Mark> {
        private Optional<Boolean> present(ReadClient client, Mark target, Location location) {
            return read(client, target, UUID.fromString(location.object()))
                    .filter(c -> inThread(c, target))
                    .map(c -> c.reactions()
                            .getOrDefault(location.place(), Set.of())
                            .contains(client.principal().account()));
        }

        @Override
        public PerformResult perform(Action<Mark, ActionClient> action) {
            var mark = action.target();
            var location = mark.message().orElseThrow();
            if (present(action.client(), mark, location).orElse(true)) return Failure.REFUSED;
            if (!action.client().send(REACT, new Reaction(UUID.fromString(location.object()), location.place())))
                return Failure.REFUSED;
            return present(action.client(), mark, location).orElse(false) ? done(location) : Failure.UNKNOWN;
        }

        @Override
        public FindResult find(Action<Mark, ConnectionClient> action) {
            // A reaction has no delivery ID. Its presence alone cannot show who put it there.
            return Failure.UNKNOWN;
        }

        @Override
        public UndoResult undo(PerformedAction<Mark, ActionClient> action) {
            var location = action.locations().getFirst();
            var mark = action.original().target();
            if (action.client()
                    .send(COMMENT, UUID.fromString(location.object()))
                    .isEmpty()) return UndoResult.UNDONE;
            var present = present(action.client(), mark, location);
            if (present.isEmpty()) return UndoResult.REFUSED;
            if (!present.get()) return UndoResult.UNDONE;
            if (!action.client().send(UNREACT, new Reaction(UUID.fromString(location.object()), location.place())))
                return UndoResult.REFUSED;
            return present(action.client(), mark, location).orElse(true) ? UndoResult.UNKNOWN : UndoResult.UNDONE;
        }
    }

    @RequiredArgsConstructor
    private final class Resolution implements ActionHandler<ActionInput.Address> {
        private final boolean resolve;

        private Optional<Comment> root(ReadClient client, ActionInput.Address target) {
            return target.thread()
                    .flatMap(id -> read(client, target, UUID.fromString(id)))
                    .filter(c -> c.parentCommentId() == null
                            && client.principal().account().equals(c.createdById()));
        }

        @Override
        public PerformResult perform(Action<ActionInput.Address, ActionClient> action) {
            var before = root(action.client(), action.target());
            if (before.isEmpty() || before.get().resolved() == resolve) return Failure.REFUSED;
            if (!action.client()
                    .send(
                            resolve ? RESOLVE : UNRESOLVE,
                            UUID.fromString(before.get().id()))) return Failure.REFUSED;
            return root(action.client(), action.target())
                            .filter(row -> row.resolved() == resolve)
                            .isPresent()
                    ? done(location(before.get()))
                    : Failure.UNKNOWN;
        }

        @Override
        public FindResult find(Action<ActionInput.Address, ConnectionClient> action) {
            return Failure.UNKNOWN;
        }
    }
}
