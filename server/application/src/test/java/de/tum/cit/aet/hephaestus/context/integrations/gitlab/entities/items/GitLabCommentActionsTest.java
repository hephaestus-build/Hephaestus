package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.connections.integrations.UnconfirmedAction;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes.Author;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes.Discussion;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes.Note;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

@Tag("unit")
class GitLabCommentActionsTest implements Requests.Transport {
    private final GitLabSelection subjects = mock();
    private final List<GitLabNotes.Position> positions = new ArrayList<>();
    private boolean moved;
    private final List<String> writes = new ArrayList<>();
    private final List<String> guards = new ArrayList<>();
    private final Map<String, ActionDispatcher.Recorded> receipts = new HashMap<>();
    private final ActionDispatcher dispatcher =
            new ActionDispatcher(new GitLabActions(subjects).actions(), key -> Optional.ofNullable(receipts.get(key)));
    private final Requests.ConnectionClient client =
            new Requests.ConnectionClient(new Requests.Receiver(1, 2), this, new GitLabIntegration().reads());
    private final Integration.State current =
            new Integration.State(new ProviderVersion("head"), "readers", "review:7", "open");
    private final ActionInput.Address thread = new ActionInput.Address("4", Optional.of("7"));
    private final List<Note> messages =
            new ArrayList<>(List.of(new Note(7, new Author(11, false), "Why?", false, false, 44, Instant.EPOCH)));
    private final GitLabCalls.Access gitlab = mock(GitLabCalls.Access.class, call -> {
        if (call.getMethod().getName().equals("read")) {
            assertThat(call.getArgument(2, String.class))
                    .isEqualTo("/projects/33/merge_requests/12/discussions?per_page=100&page={page}");
            return ResponseEntity.ok(new Discussion[] {new Discussion("7", messages)});
        }
        if (!call.getMethod().getName().equals("send")) throw new AssertionError(call.getMethod());
        call.getArgument(1, ProviderWriteGuard.class).requireAllowed(call.getArgument(2, String.class));
        var method = call.getArgument(3, HttpMethod.class);
        writes.add(method + " " + call.getArgument(6, String.class));
        if (HttpMethod.DELETE.equals(method)) {
            messages.removeLast();
            return ResponseEntity.noContent().build();
        }
        if (call.getArgument(4, Map.class).get("resolved") instanceof Boolean resolved) {
            var first = messages.getFirst();
            messages.set(0, started(first.author().id(), resolved, 5L));
            return ResponseEntity.ok(new Discussion("7", messages));
        }
        String text = (String) call.getArgument(4, Map.class).get("body");
        var result = new Note(8, new Author(5, true), text, false, false, 44, Instant.EPOCH);
        if (HttpMethod.PUT.equals(method)) messages.removeLast();
        messages.add(result);
        if (call.getArgument(4, Map.class).get("position") instanceof GitLabNotes.Position position) {
            positions.add(position);
            return ResponseEntity.ok(new Discussion("8", List.of(result)));
        }
        return ResponseEntity.ok(result);
    });

    @Override
    public Requests.Principal principal() {
        return new Requests.Principal(1, 2, 3, "gitlab", "", "5");
    }

    @Override
    @SuppressWarnings("unchecked")
    public <Q, R> R read(Requests.Read<Q, R> op, Q request) {
        if (op == GitLabWorkRequests.REVISION) {
            String head = moved ? "later" : "head";
            return (R) new GitLabWorkRequests.Revision(
                    44,
                    33,
                    12,
                    "opened",
                    head,
                    false,
                    false,
                    false,
                    Instant.EPOCH,
                    "1",
                    new GitLabWorkRequests.Refs("base", "start", head));
        }
        if (op == GitLabWorkRequests.DIFFS)
            return (R) List.of(
                    new GitLabWorkRequests.Diff("limit.ts", "old.ts", "@@ -0,0 +1 @@\n+limit();", false, false));
        return GitLabNotes.read(gitlab, op, request);
    }

    @Override
    public <Q, R> R change(Requests.Change<Q, R> op, Q request) {
        return GitLabNotes.change(gitlab, op, request, principal().account());
    }

    @BeforeEach
    void select() {
        when(subjects.current(new Requests.Receiver(1, 2), 4))
                .thenReturn(Optional.of(new GitLabSelection.Work(
                        new Requests.Receiver(1, 2),
                        "4",
                        "gitlab.merge_request",
                        44,
                        33,
                        "org/repo",
                        12,
                        88,
                        77,
                        "head",
                        "now",
                        "Fix",
                        "",
                        Set.of(),
                        "OPEN",
                        Instant.EPOCH,
                        null,
                        null,
                        null,
                        "base")));
    }

    private UnconfirmedAction<?> action(String name, String key, ActionInput input) {
        var target = dispatcher.declaration(name).target(input, current);
        return new UnconfirmedAction<>(principal(), name, key, "marker-" + key, target);
    }

    @Test
    void pinsALineToTheDiffIncludingTheOldPathAndRefusesAChangedHead() {
        var address = new ActionInput.Address("4", Optional.empty());
        var input = new ActionInput.Comment(address, Optional.of("limit.ts#L1"), "Explain the fallback.");
        var posted = (ActionHandler.Performed) dispatcher.perform(action("comment", "one", input), client, guards::add);
        assertThat(posted.locations()).containsExactly(new ActionHandler.Location("note:8", "8"));
        assertThat(positions)
                .containsExactly(new GitLabNotes.Position("base", "start", "head", "old.ts", "limit.ts", 1));
        var absent = new ActionInput.Comment(address, Optional.of("other.ts#L1"), "Explain it.");
        assertThat(dispatcher.perform(action("comment", "absent", absent), client, guards::add))
                .isEqualTo(ActionHandler.Failure.REFUSED);
        moved = true;
        assertThat(dispatcher.perform(action("comment", "later", input), client, guards::add))
                .isEqualTo(ActionHandler.Failure.REFUSED);
        assertThat(writes).containsExactly("POST /projects/33/merge_requests/12/discussions");
        assertThat(guards).containsExactly("gitlab.comment");
    }

    @Test
    void confirmsAReplyByItsMarkerAndEditsAndRemovesOnlyTheSameNote() {
        var reply = action("reply", "first", new ActionInput.Reply(thread, "The check failed.", Optional.of("proof")));
        var posted = (ActionHandler.Performed) dispatcher.perform(reply, client, guards::add);
        var location = new ActionHandler.Location("note:8", "7");
        assertThat(posted.locations()).containsExactly(location);
        assertThat(messages.getLast().body()).contains("<!-- hephaestus-provenance:1 proof -->");
        assertThat(dispatcher.find(reply, client)).isEqualTo(new UnconfirmedAction.Resolution.Confirmed(posted));
        receipts.put(
                "first", new ActionDispatcher.Recorded(principal(), "reply", "first", "4", thread.thread(), posted));
        var other = new ActionHandler.Location("note:8", "9");
        var wrong = action("edit", "other", new ActionInput.Edit(thread, "first", other, "Unsafe"));
        assertThatThrownBy(() -> dispatcher.perform(wrong, client, guards::add)).isInstanceOf(SecurityException.class);
        var correction = action("edit", "second", new ActionInput.Edit(thread, "first", location, "The check passed."));
        assertThat(dispatcher.perform(correction, client, guards::add)).isEqualTo(posted);
        assertThat(messages.getLast().body()).startsWith("The check passed.");
        var remove = action("reply", "first", new ActionInput.Remove(thread, "first"));
        assertThat(dispatcher.undo(remove, client, guards::add)).isEqualTo(ActionHandler.UndoResult.UNDONE);
        assertThat(messages).hasSize(1);
        assertThat(writes)
                .containsExactly(
                        "POST /projects/33/merge_requests/12/discussions/7/notes",
                        "PUT /projects/33/merge_requests/12/discussions/7/notes/8",
                        "DELETE /projects/33/merge_requests/12/discussions/7/notes/8");
        assertThat(guards).containsExactly("gitlab.reply", "gitlab.edit", "gitlab.remove");
    }

    private static Note started(long author, boolean resolved, Long by) {
        var resolver = resolved ? new Author(by, true) : null;
        return new Note(
                7, new Author(author, true), "Finding", false, false, 44, Instant.EPOCH, true, resolved, resolver);
    }

    @Test
    void resolvesAndReopensTheThreadThatItStarted() {
        messages.set(0, started(5, false, 5L));
        var resolve = action("resolve", "first", new ActionInput.Resolve(thread));
        assertThat(dispatcher.find(resolve, client)).isEqualTo(UnconfirmedAction.Resolution.Unresolved.UNKNOWN);
        var done = (ActionHandler.Performed) dispatcher.perform(resolve, client, guards::add);
        assertThat(dispatcher.find(resolve, client)).isEqualTo(new UnconfirmedAction.Resolution.Confirmed(done));
        var reopen = action("reopen", "second", new ActionInput.Reopen(thread));
        assertThat(dispatcher.perform(reopen, client, guards::add)).isEqualTo(done);
        assertThat(writes)
                .containsExactly(
                        "PUT /projects/33/merge_requests/12/discussions/7",
                        "PUT /projects/33/merge_requests/12/discussions/7");
        assertThat(guards).containsExactly("gitlab.resolve", "gitlab.reopen");
    }

    @Test
    void leavesAThreadOfAnotherPersonAndAThreadThatAPersonResolved() {
        var resolve = action("resolve", "first", new ActionInput.Resolve(thread));
        messages.set(0, started(11, false, 5L));
        assertThat(dispatcher.perform(resolve, client, guards::add)).isEqualTo(ActionHandler.Failure.REFUSED);
        var reopen = action("reopen", "second", new ActionInput.Reopen(thread));
        messages.set(0, started(5, true, 11L));
        assertThat(dispatcher.perform(reopen, client, guards::add)).isEqualTo(ActionHandler.Failure.REFUSED);
        // A thread on an issue has nothing to resolve.
        messages.set(0, new Note(7, new Author(5, true), "Finding", false, false, 44, Instant.EPOCH));
        assertThat(dispatcher.perform(resolve, client, guards::add)).isEqualTo(ActionHandler.Failure.REFUSED);
        assertThat(writes).isEmpty();
    }

    @Test
    void aLostThreadOrARevokedLeaseStopsBeforeSending() {
        var reply = action("reply", "first", new ActionInput.Reply(thread, "A reply"));
        assertThatThrownBy(() -> dispatcher.perform(reply, client, operation -> {
                    throw new SecurityException();
                }))
                .isInstanceOf(SecurityException.class);
        messages.clear();
        assertThat(dispatcher.perform(reply, client, guards::add)).isEqualTo(ActionHandler.Failure.REFUSED);
        assertThat(writes).isEmpty();
    }

    @Test
    void refusesAnInternalNoteOrANoteOfAnotherMergeRequest() {
        var reply = action("reply", "first", new ActionInput.Reply(thread, "A reply"));
        messages.set(0, new Note(7, new Author(11, false), "Hidden", true, false, 44, Instant.EPOCH));
        assertThat(dispatcher.perform(reply, client, guards::add)).isEqualTo(ActionHandler.Failure.REFUSED);
        messages.set(0, new Note(7, new Author(11, false), "Other", false, false, 99, Instant.EPOCH));
        assertThat(dispatcher.perform(reply, client, guards::add)).isEqualTo(ActionHandler.Failure.REFUSED);
        assertThat(writes).isEmpty();
    }
}
