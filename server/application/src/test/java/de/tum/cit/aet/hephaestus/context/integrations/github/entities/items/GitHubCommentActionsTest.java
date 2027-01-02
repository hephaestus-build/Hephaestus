package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.connections.integrations.UnconfirmedAction;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.ActionsContract;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Author;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Message;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlTestResponses;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitHubCommentActionsTest implements Requests.Transport, ActionsContract {
    private final GitHubSubjects subjects = mock();
    private final GitHubRequests requests = new GitHubRequests();
    private final List<String> writes = new ArrayList<>();
    private final List<String> guards = new ArrayList<>();
    private final List<Map<String, Object>> sent = new ArrayList<>();
    private final Map<String, ActionDispatcher.Recorded> receipts = new HashMap<>();
    private final ActionDispatcher dispatcher =
            new ActionDispatcher(new GitHubActions(subjects).actions(), key -> Optional.ofNullable(receipts.get(key)));
    private final Requests.ConnectionClient client =
            new Requests.ConnectionClient(new Requests.Receiver(1, 2), this, requests.reads());
    private final Integration.State current =
            new Integration.State(new ProviderVersion("head"), "readers", "review:7", "open");
    private final ActionInput.Address thread = new ActionInput.Address("4", Optional.of("7"));
    private final List<Message> messages =
            new ArrayList<>(List.of(new Message(7, new Author(11), "Why?", null, null, Instant.EPOCH, null)));
    private final List<Message> reactions = new ArrayList<>();
    private boolean startedByTheApp = true;
    private boolean resolved;
    private long resolver = 5;
    private final GitHubCalls.Access github = mock(GitHubCalls.Access.class, call -> {
        if (call.getMethod().getName().equals("read")) {
            String path = call.getArgument(2, String.class);
            assertThat(path)
                    .isIn(
                            "/repos/org/repo/pulls/12/comments?per_page=100&page={page}",
                            "/repos/org/repo/issues/12/comments?per_page=100&page={page}",
                            "/repos/org/repo/pulls/comments/7/reactions?per_page=100&page={page}");
            return ResponseEntity.ok((path.contains("/reactions") ? reactions : messages).toArray(Message[]::new));
        }
        if (call.getMethod().getName().equals("graphQl"))
            return graphQl(call.getArguments().length == 2 ? call.getArgument(1, ProviderWriteGuard.class) : null);
        if (!call.getMethod().getName().equals("send")) throw new AssertionError(call.getMethod());
        call.getArgument(1, ProviderWriteGuard.class).requireAllowed(call.getArgument(2, String.class));
        var method = call.getArgument(3, HttpMethod.class);
        String path = call.getArgument(6, String.class);
        writes.add(method + " " + path);
        boolean reacting = path.contains("/reactions");
        if (HttpMethod.DELETE.equals(method)) {
            (reacting ? reactions : messages).removeLast();
            return ResponseEntity.noContent().build();
        }
        if (reacting) {
            String emoji = (String) call.getArgument(4, Map.class).get("content");
            reactions.add(new Message(21, new Author(5), null, emoji, null, Instant.EPOCH, null));
            return ResponseEntity.ok(reactions.getLast());
        }
        sent.add(call.getArgument(4));
        String text = (String) call.getArgument(4, Map.class).get("body");
        var result = new Message(8, new Author(5), text, null, 7L, Instant.EPOCH, null);
        if (HttpMethod.PATCH.equals(method)) messages.removeLast();
        messages.add(result);
        return ResponseEntity.ok(result);
    });

    /** As the client of GitHub: a refusal by the guard comes out as the cause of a failed transport. */
    private HttpGraphQlClient graphQl(@Nullable ProviderWriteGuard guard) {
        return HttpGraphQlClient.builder(WebClient.builder())
                .interceptor(new GraphQlClientInterceptor() {
                    @Override
                    public Mono<ClientGraphQlResponse> intercept(ClientGraphQlRequest request, Chain chain) {
                        String document = request.getDocument();
                        if (!document.startsWith("mutation"))
                            return Mono.just(GitHubGraphQlTestResponses.decode("""
                                    {"data":{"viewer":{"databaseId":5},"repository":{"pullRequest":{"reviewThreads":{
                                    "pageInfo":{"hasNextPage":false,"endCursor":null},"nodes":[
                                    {"id":"GONE","isResolved":false,"resolvedBy":null,"comments":{"nodes":[]}},
                                    {"id":"T_7","isResolved":%s,"resolvedBy":%s,"comments":{"nodes":[
                                    {"fullDatabaseId":"7","viewerDidAuthor":%s}]}}]}}}}}
                                    """.formatted(
                                            resolved,
                                            resolved ? "{\"databaseId\":" + resolver + "}" : "null",
                                            startedByTheApp)));
                        return Mono.defer(() -> {
                            String mutation =
                                    document.contains("unresolve") ? "unresolveReviewThread" : "resolveReviewThread";
                            Objects.requireNonNull(guard).requireAllowed("scm.graphql." + mutation);
                            writes.add(mutation + " " + request.getVariables().get("id"));
                            resolved = mutation.equals("resolveReviewThread");
                            return Mono.just(GitHubGraphQlTestResponses.decode(
                                    "{\"data\":{\"" + mutation + "\":{\"thread\":{\"id\":\"T_7\"}}}}"));
                        });
                    }
                })
                .build();
    }

    @Override
    public Requests.Principal principal() {
        return new Requests.Principal(1, 2, 3, "github", "", "5");
    }

    @Override
    public <Q, R> R read(Requests.Read<Q, R> op, Q request) {
        return requests.read(github, op, request);
    }

    @Override
    public <Q, R> R change(Requests.Change<Q, R> op, Q request) {
        return requests.change(github, op, request);
    }

    @BeforeEach
    void select() {
        when(subjects.find(1, 2, 4))
                .thenReturn(Optional.of(new GitHubSubjects.Subject(
                        4, "node", "org/repo", 12, new ItemKind(ItemKind.GITHUB_PULL_REQUEST))));
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public Ground ground() {
        return new Ground(
                client,
                new GitHubActions(subjects).actions(),
                "head",
                new ActionInput.Address("4", Optional.empty()),
                "limit.ts#L1",
                thread,
                new ActionHandler.Location("review:7", "org/repo#12"),
                Optional.empty());
    }

    @Override
    public List<String> shown() {
        var shown = new ArrayList<>(List.of("resolved " + resolved));
        for (var message : messages) if (message.by("5")) shown.add(Objects.requireNonNull(message.body()));
        for (var reaction : reactions) shown.add(Objects.requireNonNull(reaction.content()));
        return shown;
    }

    private UnconfirmedAction<?> action(String name, String key, ActionInput input) {
        var target = dispatcher.declaration(name).target(input, current);
        return new UnconfirmedAction<>(principal(), name, key, "marker-" + key, target);
    }

    /** GitHub moves the comment with the code, or calls it outdated, only when it knows the commit that was read. */
    @Test
    void pinsALineToTheCommitThatWasReadAndFindsTheCommentAgain() {
        var address = new ActionInput.Address("4", Optional.empty());
        var input = new ActionInput.Comment(address, Optional.of("limit.ts#L12"), "Explain the limit.");
        var comment = action("comment", "one", input);
        assertThat(dispatcher.find(comment, client)).isNotInstanceOf(UnconfirmedAction.Resolution.Confirmed.class);
        var posted = (ActionHandler.Performed) dispatcher.perform(comment, client, guards::add);
        assertThat(new HashMap<Object, Object>(sent.getFirst()))
                .containsAllEntriesOf(
                        Map.<Object, Object>of("commit_id", "head", "path", "limit.ts", "line", 12, "side", "RIGHT"));
        assertThat(dispatcher.find(comment, client)).isEqualTo(new UnconfirmedAction.Resolution.Confirmed(posted));
        assertThat(writes).containsExactly("POST /repos/org/repo/pulls/12/comments");
    }

    @Test
    void confirmsAReplyByItsMarkerAndEditsAndRemovesOnlyTheSameMessage() {
        var reply = action("reply", "first", new ActionInput.Reply(thread, "The check failed.", Optional.of("proof")));
        var posted = (ActionHandler.Performed) dispatcher.perform(reply, client, guards::add);
        var location = new ActionHandler.Location("review:8", "org/repo#12");
        assertThat(posted.locations()).containsExactly(location);
        assertThat(messages.getLast().body()).contains("<!-- hephaestus-provenance:1 proof -->");
        assertThat(dispatcher.find(reply, client)).isEqualTo(new UnconfirmedAction.Resolution.Confirmed(posted));
        receipts.put(
                "first", new ActionDispatcher.Recorded(principal(), "reply", "first", "4", thread.thread(), posted));
        var other = new ActionHandler.Location("issue:8", "org/repo#12");
        var wrong = action("edit", "other", new ActionInput.Edit(thread, "first", other, "Unsafe"));
        assertThatThrownBy(() -> dispatcher.perform(wrong, client, guards::add)).isInstanceOf(SecurityException.class);
        var correction = action("edit", "second", new ActionInput.Edit(thread, "first", location, "The check passed."));
        assertThat(dispatcher.perform(correction, client, guards::add)).isEqualTo(posted);
        assertThat(messages.getLast().body()).startsWith("The check passed.");
        var remove = action("reply", "first", new ActionInput.Remove(thread, "first"));
        when(subjects.find(1, 2, 4)).thenReturn(Optional.empty());
        assertThat(dispatcher.undo(remove, client, guards::add))
                .as("the workspace no longer has the repository, so the comment stays")
                .isEqualTo(ActionHandler.UndoResult.REFUSED);
        select();
        assertThat(dispatcher.undo(remove, client, guards::add)).isEqualTo(ActionHandler.UndoResult.UNDONE);
        assertThat(messages).hasSize(1);
        assertThat(dispatcher.undo(remove, client, guards::add))
                .as("a message that somebody already deleted counts as removed, and nothing is written")
                .isEqualTo(ActionHandler.UndoResult.UNDONE);
        assertThat(writes)
                .containsExactly(
                        "POST /repos/org/repo/pulls/12/comments/7/replies",
                        "PATCH /repos/org/repo/pulls/comments/8",
                        "DELETE /repos/org/repo/pulls/comments/8");
        assertThat(guards).containsExactly("github.reply", "github.edit", "github.remove");
    }

    /** A person who asks in a thread of the code can want everybody to read the answer. */
    @Test
    void writesAnAnswerForEverybodyUnderThePullRequestAndNotInTheThread() {
        var reply = action(
                "reply",
                "first",
                new ActionInput.Reply(thread, "It is fixed.", Optional.empty(), ActionInput.Reach.TOP));
        var posted = (ActionHandler.Performed) dispatcher.perform(reply, client, guards::add);
        assertThat(posted.locations()).containsExactly(new ActionHandler.Location("issue:8", "org/repo#12"));
        assertThat(writes).containsExactly("POST /repos/org/repo/issues/12/comments");
        var both = new ActionInput.Reply(thread, "It is fixed.", Optional.empty(), ActionInput.Reach.BOTH);
        assertThatThrownBy(() -> action("reply", "second", both)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void resolvesAndReopensTheThreadThatItStarted() {
        var resolve = action("resolve", "first", new ActionInput.Resolve(thread));
        assertThat(dispatcher.find(resolve, client)).isEqualTo(UnconfirmedAction.Resolution.Unresolved.UNKNOWN);
        var done = (ActionHandler.Performed) dispatcher.perform(resolve, client, guards::add);
        assertThat(done.locations()).containsExactly(new ActionHandler.Location("thread:T_7", "review:7"));
        assertThat(dispatcher.find(resolve, client)).isEqualTo(new UnconfirmedAction.Resolution.Confirmed(done));
        var reopen = action("reopen", "second", new ActionInput.Reopen(thread));
        assertThat(dispatcher.perform(reopen, client, guards::add)).isEqualTo(done);
        assertThat(writes).containsExactly("resolveReviewThread T_7", "unresolveReviewThread T_7");
        assertThat(guards).containsExactly("github.resolve", "github.reopen");
    }

    @Test
    void leavesAThreadOfAnotherPersonAndAThreadThatAPersonResolved() {
        var resolve = action("resolve", "first", new ActionInput.Resolve(thread));
        startedByTheApp = false;
        assertThat(dispatcher.perform(resolve, client, guards::add)).isEqualTo(ActionHandler.Failure.REFUSED);
        startedByTheApp = true;
        var conversation = new ActionInput.Address("4", Optional.of("issue:7"));
        assertThat(dispatcher.perform(
                        action("resolve", "talk", new ActionInput.Resolve(conversation)), client, guards::add))
                .isEqualTo(ActionHandler.Failure.REFUSED);
        resolved = true;
        resolver = 11;
        var reopen = action("reopen", "second", new ActionInput.Reopen(thread));
        assertThat(dispatcher.perform(reopen, client, guards::add)).isEqualTo(ActionHandler.Failure.REFUSED);
        assertThat(writes).isEmpty();
    }

    @Test
    void givesTheWriterTheRefusalItselfAndNotAFailedTransport() {
        var resolve = action("resolve", "first", new ActionInput.Resolve(thread));
        var refusal = new SecurityException("The lease ended");
        assertThatThrownBy(() -> dispatcher.perform(resolve, client, operation -> {
                    throw refusal;
                }))
                .isSameAs(refusal);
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
}
