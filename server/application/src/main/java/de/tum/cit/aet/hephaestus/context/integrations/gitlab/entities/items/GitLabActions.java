package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Absence;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Act;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Usage;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ReadClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes.Discussion;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes.Note;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes.OnNote;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes.Write;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSelection.Work;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component("gitLabCommentActions")
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitLabActions {
    private final GitLabSelection selection;

    public List<Act<?>> actions() {
        var comment = new ActionHandler.ReversibleAction<>(
                "comment", Target.class, Absence.INCONCLUSIVE, new Send(GitLabNotes.COMMENT));
        var reply = new ActionHandler.ReversibleAction<>(
                "reply", Target.class, Absence.INCONCLUSIVE, new Send(GitLabNotes.REPLY));
        var react = new ActionHandler.ReversibleAction<>(
                "react", Target.class, Absence.PROVES_NO_EFFECT, new Send(GitLabNotes.REACT));
        var edit = new ActionHandler.Edit<>(
                "edit", Target.class, Absence.INCONCLUSIVE, new Send(GitLabNotes.EDIT), Set.of(comment, reply));
        return List.of(
                new Act<>(
                        Operation.COMMENT,
                        comment,
                        Set.of(GitLabNotes.COMMENT),
                        Set.of(GitLabNotes.REMOVE),
                        new Usage<>(
                                "Start a discussion. Use path#Lnumber for a new line in the merge request.",
                                Target::of)),
                new Act<>(
                        Operation.REPLY,
                        reply,
                        Set.of(GitLabNotes.REPLY),
                        Set.of(GitLabNotes.REMOVE),
                        new Usage<>("Answer the thread where the author asked.", Target::of)),
                new Act<>(
                        Operation.EDIT,
                        edit,
                        Set.of(GitLabNotes.EDIT),
                        Set.of(),
                        new Usage<>("Correct your own comment in place.", Target::of)),
                new Act<>(
                        Operation.REACT,
                        react,
                        Set.of(GitLabNotes.REACT),
                        Set.of(GitLabNotes.REMOVE),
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
                Set.of(resolve ? GitLabNotes.RESOLVE : GitLabNotes.REOPEN),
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
            String originalKey)
            implements ActionHandler.EditTarget {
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
                            "");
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
                default -> throw new IllegalArgumentException("Unsupported GitLab action");
            };
        }

        String emoji() {
            return switch (text) {
                case "👀", "eyes" -> "eyes";
                case "+1", "thumbsup" -> "thumbsup";
                case "-1", "thumbsdown" -> "thumbsdown";
                case "heart", "rocket", "tada" -> text;
                default -> throw new IllegalArgumentException("Invalid GitLab reaction");
            };
        }

        @Override
        public String toString() {
            return "GitLab target " + item;
        }
    }

    private static String marker(String key) {
        return "<!-- hephaestus:v1 key=" + key + " part=action -->";
    }

    private Optional<Work> work(ReadClient client, String item) {
        var owner = client.principal();
        return selection.current(new Receiver(owner.workspace(), owner.connection()), Long.parseLong(item));
    }

    private static List<Discussion> discussions(ReadClient client, Work work, Optional<String> thread) {
        return client.send(GitLabNotes.DISCUSSIONS, work.subject()).stream()
                .filter(d ->
                        d.visible(work.nativeId()) && thread.map(d.id()::equals).orElse(true))
                .toList();
    }

    private static Optional<Note> note(ReadClient client, Work work, Location location) {
        return discussions(client, work, Optional.of(location.place())).stream()
                .flatMap(d -> d.notes().stream())
                .filter(n -> n.location(location.place()).equals(location))
                .findFirst();
    }

    @RequiredArgsConstructor
    private final class Resolution implements ActionHandler<ActionInput.Address> {
        private final boolean resolve;

        private Optional<Discussion> discussion(ReadClient client, Work work, ActionInput.Address target) {
            return discussions(client, work, Optional.of(target.thread().orElseThrow())).stream()
                    .filter(d -> d.notes().getFirst().by(client.principal().account()))
                    .findFirst();
        }

        private static Performed done(Work work, Discussion discussion) {
            return new Performed(List.of(
                    new Location("discussion:" + discussion.id(), work.subject().path())));
        }

        @Override
        public PerformResult perform(Action<ActionInput.Address, ActionClient> action) {
            var client = action.client();
            var work = work(client, action.target().item()).orElse(null);
            if (work == null) return Failure.REFUSED;
            var discussion = discussion(client, work, action.target()).orElse(null);
            if (discussion == null || !discussion.resolved().equals(Optional.of(!resolve))) return Failure.REFUSED;
            // Who resolved the thread decided that it is done.
            if (!resolve && !discussion.resolvedBy(client.principal().account())) return Failure.REFUSED;
            boolean confirmed = client.sendAtTransport(
                    resolve ? GitLabNotes.RESOLVE : GitLabNotes.REOPEN,
                    permit -> new GitLabNotes.Resolution(work.subject(), discussion.id(), permit));
            return confirmed ? done(work, discussion) : Failure.UNKNOWN;
        }

        @Override
        public FindResult find(Action<ActionInput.Address, ConnectionClient> action) {
            var client = action.client();
            var work = work(client, action.target().item()).orElse(null);
            if (work == null) return Failure.REFUSED;
            return discussion(client, work, action.target())
                    .filter(d -> d.resolved().equals(Optional.of(resolve)))
                    .<FindResult>map(d -> done(work, d))
                    .orElse(FindResult.Missing.ABSENT);
        }
    }

    @RequiredArgsConstructor
    private final class Send implements ActionHandler.Reversible<GitLabActions.Target> {
        private final Change<Write, Optional<Location>> operation;

        @Override
        public PerformResult perform(Action<GitLabActions.Target, ActionClient> action) {
            var target = action.target();
            var client = action.client();
            var work = work(client, target.item()).orElse(null);
            if (work == null) return Failure.REFUSED;
            var position = target.line()
                    .flatMap(place -> GitLabDiffs.position(
                            client,
                            work.subject(),
                            work.nativeId(),
                            target.revision().value(),
                            place));
            if (target.line().isPresent() && (operation != GitLabNotes.COMMENT || position.isEmpty()))
                return Failure.REFUSED;
            var thread = target.thread();
            if (operation == GitLabNotes.COMMENT && thread.isPresent()) return Failure.REFUSED;
            if (operation == GitLabNotes.REPLY
                    && (thread.isEmpty() || discussions(client, work, thread).size() != 1)) return Failure.REFUSED;
            if (target.message().isPresent()) {
                var location = target.location();
                if (thread.isPresent() && !thread.get().equals(location.place())) return Failure.REFUSED;
                var found = note(client, work, location).orElse(null);
                if (found == null
                        || (operation == GitLabNotes.EDIT
                                && !found.by(client.principal().account()))) return Failure.REFUSED;
                thread = Optional.of(location.place());
            }
            var destination = thread;
            var body =
                    operation == GitLabNotes.REACT ? target.emoji() : target.text() + "\n\n" + marker(action.marker());
            var location = client.sendAtTransport(
                    operation,
                    guard -> new Write(work.subject(), destination, target.message(), body, position, guard));
            if (location.isEmpty()
                    || (operation == GitLabNotes.EDIT && !location.get().equals(target.location())))
                return Failure.UNKNOWN;
            return new Performed(List.of(location.get()));
        }

        @Override
        public FindResult find(Action<GitLabActions.Target, ConnectionClient> action) {
            var target = action.target();
            var client = action.client();
            var work = work(client, target.item()).orElse(null);
            if (work == null) return Failure.REFUSED;
            var account = client.principal().account();
            if (operation == GitLabNotes.REACT) {
                if (note(client, work, target.location()).isEmpty()) return Failure.REFUSED;
                var on = new OnNote(work.subject(), target.location().object());
                for (var award : client.send(GitLabNotes.AWARDS, on)) {
                    if (award.user() != null
                            && account.equals(Long.toString(award.user().id()))
                            && target.emoji().equals(award.name()))
                        return new Performed(List.of(award.location(on.note())));
                }
            } else {
                for (var discussion : discussions(client, work, target.thread())) {
                    for (var note : discussion.notes()) {
                        var location = note.location(discussion.id());
                        if (operation == GitLabNotes.EDIT && !location.equals(target.location())) continue;
                        if (note.by(account)
                                && note.body() != null
                                && note.body().endsWith(marker(action.marker())))
                            return new Performed(List.of(location));
                    }
                }
            }
            return FindResult.Missing.ABSENT;
        }

        @Override
        public Optional<String> preview(ConnectionClient client, ActionInput.Address address, Location location) {
            if (address.thread().isPresent() && !address.thread().get().equals(location.place()))
                return Optional.empty();
            return work(client, address.item())
                    .flatMap(work -> note(client, work, location))
                    .filter(note -> note.by(client.principal().account()))
                    .map(Note::body)
                    .map(body -> body.split("<!-- hephaestus", 2)[0].stripTrailing());
        }

        @Override
        public UndoResult undo(PerformedAction<GitLabActions.Target, ActionClient> action) {
            var client = action.client();
            var target = action.original().target();
            var work = work(client, target.item()).orElse(null);
            if (work == null) return UndoResult.REFUSED;
            var location = action.locations().getFirst();
            var account = client.principal().account();
            if (operation == GitLabNotes.REACT) {
                if (!target.location().object().equals(location.place())) return UndoResult.REFUSED;
                var on = new OnNote(work.subject(), location.place());
                if (client.send(GitLabNotes.AWARDS, on).stream()
                        .noneMatch(award -> award.user() != null
                                && account.equals(Long.toString(award.user().id()))
                                && location.equals(award.location(on.note())))) return UndoResult.UNDONE;
            } else {
                var current = note(client, work, location).orElse(null);
                if (current == null) return UndoResult.UNDONE;
                if (!current.by(account)) return UndoResult.REFUSED;
            }
            client.sendAtTransport(
                    GitLabNotes.REMOVE,
                    guard -> new Write(
                            work.subject(),
                            operation == GitLabNotes.REACT ? Optional.empty() : Optional.of(location.place()),
                            Optional.of(location),
                            "",
                            Optional.empty(),
                            guard));
            return UndoResult.UNDONE;
        }
    }
}
