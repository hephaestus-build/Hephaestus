package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Absence;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput.Reach;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Act;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Usage;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ReadClient;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Message;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.ReviewThread;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Write;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component("gitHubCommentActions")
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitHubActions {
    private final GitHubSubjects subjects;

    public List<Act<?>> actions() {
        var comment = new ActionHandler.ReversibleAction<>(
                "comment", Target.class, Absence.INCONCLUSIVE, new Send(GitHubRequests.COMMENT));
        var reply = new ActionHandler.ReversibleAction<>(
                "reply", Target.class, Absence.INCONCLUSIVE, new Send(GitHubRequests.REPLY));
        var react = new ActionHandler.ReversibleAction<>(
                "react", Target.class, Absence.PROVES_NO_EFFECT, new Send(GitHubRequests.REACT));
        var edit = new ActionHandler.Edit<>(
                "edit", Target.class, Absence.INCONCLUSIVE, new Send(GitHubRequests.EDIT), Set.of(comment, reply));
        return List.of(
                new Act<>(
                        Operation.COMMENT,
                        comment,
                        Set.of(GitHubRequests.COMMENT),
                        Set.of(GitHubRequests.REMOVE),
                        new Usage<>(
                                "Comment on the change. Use a current path and line for a review thread.", Target::of)),
                new Act<>(
                        Operation.REPLY,
                        reply,
                        Set.of(GitHubRequests.REPLY),
                        Set.of(GitHubRequests.REMOVE),
                        new Usage<>("Answer the thread where the author asked.", Target::of, Set.of(Reach.TOP))),
                new Act<>(
                        Operation.EDIT,
                        edit,
                        Set.of(GitHubRequests.EDIT),
                        Set.of(),
                        new Usage<>("Correct your own comment in place.", Target::of)),
                new Act<>(
                        Operation.REACT,
                        react,
                        Set.of(GitHubRequests.REACT),
                        Set.of(GitHubRequests.REMOVE),
                        new Usage<>("React to one message. Use eyes while checking a question.", Target::of)),
                resolution(true),
                resolution(false));
    }

    private Act<ActionInput.Address> resolution(boolean resolve) {
        return new Act<>(
                resolve ? Operation.RESOLVE : Operation.REOPEN,
                new ActionHandler.Irreversible<>(
                        resolve ? "resolve" : "reopen",
                        ActionInput.Address.class,
                        Absence.INCONCLUSIVE,
                        new Resolution(resolve)),
                Set.of(resolve ? GitHubRequests.RESOLVE : GitHubRequests.REOPEN),
                Set.of(),
                new Usage<>(
                        resolve
                                ? "Resolve a thread that Hephaestus started when the question has been answered."
                                : "Reopen a thread that Hephaestus started and resolved when a question remains.",
                        (input, state) -> input.address()));
    }

    record Target(
            String item,
            Optional<String> thread,
            ProviderVersion revision,
            String text,
            Optional<String> line,
            Optional<Location> message,
            String originalKey,
            boolean top)
            implements ActionHandler.EditTarget {
        Target(
                String item,
                Optional<String> thread,
                ProviderVersion revision,
                String text,
                Optional<String> line,
                Optional<Location> message,
                String originalKey) {
            this(item, thread, revision, text, line, message, originalKey, false);
        }

        @Override
        public Location location() {
            return message.orElseThrow();
        }

        private static String body(String words, Optional<String> proof) {
            return proof.map(value -> words + "\n\n<!-- hephaestus-provenance:1 " + value + " -->")
                    .orElse(words);
        }

        static Target of(ActionInput input, State seen) {
            var a = input.address();
            return switch (input) {
                case ActionInput.Comment c ->
                    new Target(
                            a.item(),
                            a.thread(),
                            seen.version(),
                            body(c.text(), c.provenance()),
                            c.place(),
                            Optional.empty(),
                            "");
                case ActionInput.Reply r ->
                    new Target(
                            a.item(),
                            a.thread(),
                            seen.version(),
                            body(r.text(), r.provenance()),
                            Optional.empty(),
                            Optional.empty(),
                            "",
                            r.reach() == Reach.TOP);
                case ActionInput.React r ->
                    new Target(
                            a.item(),
                            a.thread(),
                            seen.version(),
                            r.emoji(),
                            Optional.empty(),
                            Optional.of(r.message()),
                            "");
                case ActionInput.Edit e ->
                    new Target(
                            a.item(),
                            a.thread(),
                            seen.version(),
                            body(e.text(), e.provenance()),
                            Optional.empty(),
                            Optional.of(e.message()),
                            e.originalKey());
                case ActionInput.Remove r ->
                    new Target(
                            a.item(),
                            a.thread(),
                            seen.version(),
                            "",
                            Optional.empty(),
                            Optional.empty(),
                            r.originalKey());
                default -> throw new IllegalArgumentException("Unsupported GitHub action");
            };
        }

        boolean review() {
            return message.map(m -> m.object().startsWith("review:"))
                    .orElseGet(() -> line.isPresent()
                            || (!top
                                    && thread.filter(id -> !id.startsWith("issue:"))
                                            .isPresent()));
        }

        Optional<String> parent() {
            // A comment on the whole item answers no other comment.
            return thread.filter(id -> !top).map(id -> id.startsWith("issue:") ? id : "review:" + id);
        }

        Map<String, Object> fields(String marker) {
            String body = text + "\n\n" + marker;
            if (line.isEmpty()) return Map.of("body", body);
            String place = line.orElseThrow();
            int split = place.lastIndexOf("#L");
            if (split <= 0 || !place.substring(split + 2).matches("[1-9][0-9]{0,8}"))
                throw new IllegalArgumentException("Use a current GitHub path and line");
            return Map.of(
                    "body",
                    body,
                    "commit_id",
                    revision.value(),
                    "path",
                    place.substring(0, split),
                    "line",
                    Integer.parseInt(place.substring(split + 2)),
                    "side",
                    "RIGHT");
        }

        String emoji() {
            return switch (text) {
                case "👀", "eyes" -> "eyes";
                case "+1", "-1", "laugh", "hooray", "confused", "heart", "rocket" -> text;
                default -> throw new IllegalArgumentException("Invalid GitHub reaction");
            };
        }

        @Override
        public String toString() {
            return "GitHub target " + item;
        }
    }

    private static String marker(String key) {
        return "<!-- hephaestus:v1 key=" + key + " part=action -->";
    }

    @RequiredArgsConstructor
    private final class Resolution implements ActionHandler<ActionInput.Address> {
        private final boolean resolve;

        /** GitHub resolves only a thread on the code. */
        private Optional<ReviewThread> thread(ReadClient client, ActionInput.Address target) {
            String first = target.thread().orElseThrow();
            if (first.startsWith("issue:")) return Optional.empty();
            var principal = client.principal();
            return subjects
                    .find(principal.workspace(), principal.connection(), Long.parseLong(target.item()))
                    .map(s -> new Conversation(s.nameWithOwner(), s.number(), true, Optional.empty()))
                    .stream()
                    .flatMap(at -> client.send(GitHubRequests.THREADS, at).stream())
                    .filter(found -> found.own() && first.equals(Long.toString(found.firstComment())))
                    .findFirst();
        }

        private static Performed done(ReviewThread thread) {
            return new Performed(List.of(new Location("thread:" + thread.id(), "review:" + thread.firstComment())));
        }

        @Override
        public PerformResult perform(Action<ActionInput.Address, ActionClient> action) {
            var thread = thread(action.client(), action.target()).orElse(null);
            if (thread == null || thread.resolved() == resolve) return Failure.REFUSED;
            // Who resolved the thread decided that it is done.
            if (!resolve && !thread.resolvedByApp()) return Failure.REFUSED;
            return switch (action.client()
                    .sendAtTransport(
                            resolve ? GitHubRequests.RESOLVE : GitHubRequests.REOPEN,
                            permit -> new GitHubRequests.Resolution(thread.id(), permit))) {
                case CONFIRMED -> done(thread);
                case REFUSED -> Failure.REFUSED;
                case UNKNOWN -> Failure.UNKNOWN;
            };
        }

        @Override
        public FindResult find(Action<ActionInput.Address, ConnectionClient> action) {
            return thread(action.client(), action.target())
                    .filter(found -> found.resolved() == resolve)
                    .<FindResult>map(Resolution::done)
                    .orElse(FindResult.Missing.ABSENT);
        }
    }

    @RequiredArgsConstructor
    private final class Send implements ActionHandler.Reversible<GitHubActions.Target> {
        private final Change<Write, Optional<Location>> operation;

        private Optional<Conversation> conversation(ReadClient client, GitHubActions.Target target) {
            var principal = client.principal();
            return subjects.find(principal.workspace(), principal.connection(), Long.parseLong(target.item()))
                    .map(subject -> new Conversation(
                            subject.nameWithOwner(), subject.number(), target.review(), Optional.empty()));
        }

        private boolean belongs(
                ReadClient client, Conversation conversation, String id, Optional<String> thread, boolean own) {
            return client.send(GitHubRequests.MESSAGES, conversation).stream()
                    .anyMatch(m -> id.equals(conversation.prefix() + m.id())
                            && (!own || m.by(client.principal().account()))
                            && (!conversation.review()
                                    || thread.isEmpty()
                                    || thread.orElseThrow()
                                            .equals(Long.toString(m.parent() == null ? m.id() : m.parent()))));
        }

        @Override
        public PerformResult perform(Action<GitHubActions.Target, ActionClient> action) {
            var target = action.target();
            var client = action.client();
            var work = conversation(client, target).orElse(null);
            if (work == null) return Failure.REFUSED;
            var id = operation == GitHubRequests.REPLY
                    ? target.parent()
                    : target.message().map(Location::object);
            if (id.isPresent()
                    && !belongs(client, work, id.orElseThrow(), target.thread(), operation == GitHubRequests.EDIT))
                return Failure.REFUSED;
            boolean reacting = operation == GitHubRequests.REACT;
            var at = reacting ? new Conversation(work.repository(), work.number(), work.review(), id) : work;
            var fields = reacting
                    ? Map.<String, Object>of("content", target.emoji())
                    : target.fields(marker(action.marker()));
            var location = client.sendAtTransport(operation, guard -> new Write(at, id, fields, guard));
            if (location.isEmpty()
                    || (operation == GitHubRequests.EDIT
                            && !location.orElseThrow().equals(target.location()))) return Failure.UNKNOWN;
            return new Performed(List.of(location.orElseThrow()));
        }

        @Override
        public FindResult find(Action<GitHubActions.Target, ConnectionClient> action) {
            var target = action.target();
            var client = action.client();
            var work = conversation(client, target).orElseThrow();
            boolean reacting = operation == GitHubRequests.REACT;
            var at = reacting
                    ? new Conversation(
                            work.repository(),
                            work.number(),
                            work.review(),
                            Optional.of(target.location().object()))
                    : work;
            for (Message message : client.send(GitHubRequests.MESSAGES, at)) {
                if (!message.by(client.principal().account())) continue;
                if (reacting
                        ? !target.emoji().equals(message.content())
                        : message.body() == null || !message.body().endsWith(marker(action.marker()))) continue;
                var location = GitHubRequests.location(at, message);
                if (operation == GitHubRequests.EDIT && !location.equals(target.location())) continue;
                return new Performed(List.of(location));
            }
            return FindResult.Missing.ABSENT;
        }

        @Override
        public Optional<String> preview(ConnectionClient client, ActionInput.Address address, Location location) {
            var owner = client.principal();
            var subject = subjects.find(owner.workspace(), owner.connection(), Long.parseLong(address.item()))
                    .orElse(null);
            if (subject == null) return Optional.empty();
            var conversation = new Conversation(
                    subject.nameWithOwner(),
                    subject.number(),
                    location.object().startsWith("review:"),
                    Optional.empty());
            return client.send(GitHubRequests.MESSAGES, conversation).stream()
                    .filter(m -> m.by(owner.account()) && location.equals(GitHubRequests.location(conversation, m)))
                    .map(Message::body)
                    .filter(Objects::nonNull)
                    .map(text -> {
                        int marker = text.indexOf("<!-- hephaestus");
                        return marker < 0 ? text : text.substring(0, marker);
                    })
                    .findFirst();
        }

        @Override
        public UndoResult undo(PerformedAction<GitHubActions.Target, ActionClient> action) {
            var client = action.client();
            var location = action.locations().getFirst();
            var work = conversation(client, action.original().target()).orElse(null);
            // An admin can have removed the repository since.
            if (work == null) return UndoResult.REFUSED;
            boolean reaction = operation == GitHubRequests.REACT;
            var thread = reaction ? Optional.of(location.place()) : Optional.<String>empty();
            var at = new Conversation(
                    work.repository(),
                    work.number(),
                    (reaction ? location.place() : location.object()).startsWith("review:"),
                    thread);
            if (client.send(GitHubRequests.MESSAGES, at).stream()
                    .noneMatch(
                            m -> m.by(client.principal().account()) && location.equals(GitHubRequests.location(at, m))))
                return UndoResult.UNDONE;
            client.sendAtTransport(
                    GitHubRequests.REMOVE, guard -> new Write(at, Optional.of(location.object()), Map.of(), guard));
            return UndoResult.UNDONE;
        }
    }
}
