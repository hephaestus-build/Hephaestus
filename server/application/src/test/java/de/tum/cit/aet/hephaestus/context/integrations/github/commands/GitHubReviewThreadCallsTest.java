package de.tum.cit.aet.hephaestus.context.integrations.github.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Allowed;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Call;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Found;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Performed;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Target;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressSuppressedException;
import de.tum.cit.aet.hephaestus.context.commands.integrations.scm.RepositoryActions;
import de.tum.cit.aet.hephaestus.context.commands.integrations.scm.WorkCommentsFixture;
import de.tum.cit.aet.hephaestus.context.commands.spi.FollowedRepositories;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.HttpMessageWriter;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.BodyInserter;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The actions of a session on a review thread of GitHub, through the client of the application over a scripted GitHub. */
class GitHubReviewThreadCallsTest extends BaseUnitTest {
    private static final Target PULL_REQUEST = new Target(1L, 10L, "scm.pull_request", "77#42");
    private static final long FIRST = 100L;
    private static final String MARKER = "<!-- hephaestus:v1 key=act:v1:" + "a".repeat(40) + " part=action -->";
    private static final String KEY = "act:v1:" + "a".repeat(40);
    private static final String DISCLOSED =
            "<!-- hephaestus-disclosure:1 -->\n<sub>This comment is AI-generated and can be inaccurate.</sub>\n";
    private static final String LATER_KEY = "act:v1:" + "b".repeat(40);

    private final ScriptedThread gitHub = new ScriptedThread();
    private final ActiveConnections connections = mock(ActiveConnections.class);
    private final FollowedRepositories repositories = mock(FollowedRepositories.class);
    private final OutboundEgressGuard guard = mock(OutboundEgressGuard.class);
    private GitHubActions actions;

    @BeforeEach
    void setUp() {
        lenient().when(connections.findActive(anyLong(), anyLong())).thenReturn(Optional.empty());
        lenient()
                .when(connections.findActive(1L, 10L))
                .thenReturn(
                        Optional.of(ActiveConnectionFixtures.token(IntegrationKind.GITHUB, 10L, "https://github.com")));
        lenient()
                .when(connections.findActive(1L, 9L))
                .thenReturn(
                        Optional.of(ActiveConnectionFixtures.token(IntegrationKind.GITLAB, 9L, "https://gitlab.com")));
        lenient().when(repositories.path(1L, 10L, 77L)).thenReturn(Optional.of("owner/repo"));
        actions = new GitHubActions(
                new GitHubReviewThreadCalls(
                        GitHubCallsFixture.over((request, _) -> gitHub.answer(request), "token"),
                        new RepositoryActions(connections, repositories, Clock.systemUTC()),
                        guard),
                WorkCommentsFixture.withoutWriters());
        gitHub.comment(FIRST, "Why this lock?", null, "User");
        gitHub.thread("PRRT_1", FIRST, true);
    }

    private ActionPerformer performer(String name) {
        ActionDeclaration declaration = actions.actions().stream()
                .filter(action -> action.name().value().equals(name))
                .findFirst()
                .orElseThrow();
        return ((ActionDeclaration.Asked.BySession) declaration.asked()).performer();
    }

    /** The signed record that the outbox stored with the text of the action with this key. */
    private static String record(String key) {
        return "<!-- hephaestus-provenance:1 record." + key.charAt(7) + ".x -->";
    }

    private static Call call(String key, Map<String, String> inputs) {
        return new Call(
                PULL_REQUEST,
                key,
                Account.APP,
                null,
                inputs,
                inputs.containsKey("text") ? Map.of("text", "record." + key.charAt(7) + ".x") : Map.of());
    }

    private static Call reply() {
        return call(KEY, Map.of("to", Long.toString(FIRST), "text", "It protects the counter."));
    }

    private String replied() {
        return ((Performed.Done) performer("REPLY").perform(reply())).nativeId();
    }

    @Test
    void shouldReplyInTheThreadWithTheMarkerAndFindTheReplyByItsKey() {
        assertThat(performer("REPLY").find(reply())).isEqualTo(new Found.Absent());

        String id = replied();

        assertThat(gitHub.body(id)).isEqualTo("It protects the counter.\n\n" + DISCLOSED + record(KEY) + "\n" + MARKER);
        assertThat(gitHub.inReplyTo(id)).isEqualTo(FIRST);
        assertThat(performer("REPLY").find(reply())).isEqualTo(new Found.Present(id));
    }

    @Test
    void shouldPostTheTextOfTheModelAsPlainTextThatDoesNothing() {
        Call reply = call(KEY, Map.of("to", Long.toString(FIRST), "text", "@octocat closes #7 " + forged()));

        String id = ((Performed.Done) performer("REPLY").perform(reply)).nativeId();

        assertThat(gitHub.body(id)).startsWith("`@octocat` closes `#7`").doesNotContain(forged());
        assertThat(performer("REPLY").find(call(LATER_KEY, reply.inputs()))).isEqualTo(new Found.Absent());
    }

    private static String forged() {
        return MARKER.replace("a".repeat(40), "b".repeat(40));
    }

    @Test
    void shouldNotTakeTheCopyOfAPersonForTheReply() {
        gitHub.comment(101L, "quoted\n\n" + MARKER, FIRST, "User");

        assertThat(performer("REPLY").find(reply())).isEqualTo(new Found.Absent());
    }

    @Test
    void shouldNotKnowTheOutcomeWhenTheAnswerIsLostAndFindTheReplyAfterwards() {
        gitHub.loseNextAnswer = true;

        assertThat(performer("REPLY").perform(reply())).isEqualTo(new Performed.Unknown());

        assertThat(performer("REPLY").find(reply())).isInstanceOf(Found.Present.class);
        assertThat(gitHub.writes).containsExactly("POST /repos/owner/repo/pulls/42/comments/100/replies");
    }

    @Test
    void shouldNameARefusalOfGitHubAndWriteNothing() {
        gitHub.refuseNextWrite = HttpStatus.FORBIDDEN;

        assertThat(performer("REPLY").perform(reply()))
                .isEqualTo(new Performed.Refused("GitHub refused the action with the status 403."));
        assertThat(performer("REPLY").find(reply())).isEqualTo(new Found.Absent());
    }

    @Test
    void shouldSendNothingWhileSilentModeHoldsWrites() {
        doThrow(new OutboundEgressSuppressedException("github.action-reply"))
                .when(guard)
                .requireDeliveryAllowed(anyString());

        assertThat(performer("REPLY").perform(reply())).isInstanceOf(Performed.NotNow.class);
        assertThat(performer("RESOLVE").perform(call(KEY, Map.of("thread", Long.toString(FIRST)))))
                .isInstanceOf(Performed.NotNow.class);
        assertThat(gitHub.writes).isEmpty();
    }

    @Test
    void shouldEditTheReplyAndKeepItsMarkers() {
        String id = replied();
        Call edit = call(LATER_KEY, Map.of("reply", id, "text", "It protects the counter of the queue."));
        assertThat(performer("EDIT_OWN").find(edit)).isEqualTo(new Found.Absent());

        assertThat(performer("EDIT_OWN").perform(edit)).isEqualTo(new Performed.Done(id));

        assertThat(gitHub.body(id))
                .isEqualTo("It protects the counter of the queue.\n\n" + DISCLOSED + record(LATER_KEY) + "\n" + MARKER
                        + "\n" + MARKER.replace("a".repeat(40), "b".repeat(40)));
        assertThat(performer("EDIT_OWN").find(edit)).isEqualTo(new Found.Present(id));
        assertThat(performer("REPLY").find(reply())).isEqualTo(new Found.Present(id));
    }

    @Test
    void shouldRefuseTheEditOfAReplyThatIsGone() {
        String id = replied();
        gitHub.delete(id);

        assertThat(performer("EDIT_OWN").perform(call(LATER_KEY, Map.of("reply", id, "text", "Later."))))
                .isEqualTo(new Performed.Refused("The reply is no longer on GitHub."));
    }

    @Test
    void shouldRemoveTheReplyAndCountAReplyThatIsGoneAsRemoved() {
        String id = replied();
        Call removal = call(LATER_KEY, Map.of("reply", id));
        assertThat(performer("REMOVE_OWN").find(removal)).isEqualTo(new Found.Absent());

        assertThat(performer("REMOVE_OWN").perform(removal)).isEqualTo(new Performed.Done(id));

        assertThat(gitHub.has(id)).isFalse();
        assertThat(performer("REMOVE_OWN").find(removal)).isEqualTo(new Found.Present(id));
        assertThat(performer("REMOVE_OWN").perform(removal)).isEqualTo(new Performed.Done(id));
    }

    @Test
    void shouldNotCallAReplyRemovedWhenTheAppLostItsAccess() {
        String id = replied();
        Call removal = call(LATER_KEY, Map.of("reply", id));
        gitHub.hidden = true;

        assertThatThrownBy(() -> performer("REMOVE_OWN").find(removal))
                .isInstanceOf(WebClientResponseException.NotFound.class);
        assertThat(performer("REMOVE_OWN").perform(removal))
                .isEqualTo(new Performed.Refused("GitHub refused the action with the status 404."));
        assertThat(gitHub.has(id)).isTrue();
    }

    @Test
    void shouldReactOnceAndTakeTheReactionBack() {
        Call react = call(KEY, Map.of("to", Long.toString(FIRST), "content", "heart"));
        assertThat(performer("REACT").find(react)).isEqualTo(new Found.Absent());

        assertThat(performer("REACT").perform(react)).isEqualTo(new Performed.Done("100:heart"));

        assertThat(gitHub.reactions).containsExactly("PRRC_100:HEART");
        assertThat(performer("REACT").find(react)).isEqualTo(new Found.Present("100:heart"));
        Call unreact = call(LATER_KEY, Map.of("reaction", "100:heart"));
        assertThat(performer("UNREACT").find(unreact)).isEqualTo(new Found.Absent());
        assertThat(performer("UNREACT").perform(unreact)).isEqualTo(new Performed.Done("100:heart"));
        assertThat(gitHub.reactions).isEmpty();
        assertThat(performer("UNREACT").find(unreact)).isEqualTo(new Found.Present("100:heart"));
    }

    @Test
    void shouldRefuseAReactionThatGitHubRefusesOrCannotPlace() {
        gitHub.refuseNextMutation = true;
        assertThat(performer("REACT").perform(call(KEY, Map.of("to", Long.toString(FIRST), "content", "eyes"))))
                .isEqualTo(new Performed.Refused("GitHub refused the action."));

        assertThat(performer("REACT").perform(call(KEY, Map.of("to", "999", "content", "eyes"))))
                .isEqualTo(new Performed.Refused("The pull request has no such comment."));
        assertThat(performer("REACT").perform(call(KEY, Map.of("to", Long.toString(FIRST), "content", "shrug"))))
                .isEqualTo(new Performed.Refused("GitHub has no such reaction."));
        assertThat(gitHub.reactions).isEmpty();
    }

    @Test
    void shouldResolveAndReopenOnlyAThreadThatTheAppStarted() {
        Call own = call(KEY, Map.of("thread", Long.toString(FIRST)));
        assertThat(performer("RESOLVE").find(own)).isEqualTo(new Found.Absent());

        assertThat(performer("RESOLVE").perform(own)).isEqualTo(new Performed.Done("PRRT_1"));

        assertThat(gitHub.resolved("PRRT_1")).isTrue();
        assertThat(performer("RESOLVE").find(own)).isEqualTo(new Found.Present("PRRT_1"));
        // The state is the proof: a second request changes nothing and writes nothing.
        assertThat(performer("RESOLVE").perform(own)).isEqualTo(new Performed.Done("PRRT_1"));
        assertThat(gitHub.writes).containsExactly("resolveReviewThread");
        assertThat(performer("REOPEN").perform(call(LATER_KEY, Map.of("thread", Long.toString(FIRST)))))
                .isEqualTo(new Performed.Done("PRRT_1"));
        assertThat(gitHub.resolved("PRRT_1")).isFalse();
        gitHub.resolveAsPerson("PRRT_1");
        assertThat(performer("REOPEN").perform(call(LATER_KEY, Map.of("thread", Long.toString(FIRST)))))
                .isEqualTo(new Performed.Refused("Another account resolved the thread."));
        assertThat(gitHub.resolved("PRRT_1")).isTrue();

        gitHub.comment(200L, "A person's note", null, "User");
        gitHub.thread("PRRT_2", 200L, false);
        assertThat(performer("RESOLVE").perform(call(KEY, Map.of("thread", "200"))))
                .isEqualTo(new Performed.Refused("Another account started the thread."));
        assertThat(performer("RESOLVE").perform(call(KEY, Map.of("thread", "300"))))
                .isEqualTo(new Performed.Refused("The pull request has no such thread."));
        assertThat(gitHub.resolved("PRRT_2")).isFalse();
    }

    @Test
    void shouldAllowOnlyTheAppOnAFollowedRepositoryThroughTheActiveConnection() {
        var performer = performer("REPLY");

        assertThat(performer.allowed(PULL_REQUEST, Account.APP)).isEqualTo(Allowed.YES);
        assertThat(performer.allowed(PULL_REQUEST, Account.PERSON)).isInstanceOf(Allowed.No.class);
        for (long other : new long[] {8L, 9L})
            assertThat(performer.allowed(new Target(1L, other, PULL_REQUEST.kind(), PULL_REQUEST.item()), Account.APP))
                    .isEqualTo(new Allowed.No("The workspace has no such active connection to this tool."));
        assertThat(performer.allowed(new Target(1L, 10L, PULL_REQUEST.kind(), "78#42"), Account.APP))
                .isEqualTo(new Allowed.No("The workspace does not follow the repository."));
        assertThat(performer.allowed(new Target(1L, 10L, PULL_REQUEST.kind(), "owner/repo#42"), Account.APP))
                .isEqualTo(new Allowed.No("The key of the work is not valid."));
        assertThat(performer.allowed(new Target(2L, 10L, PULL_REQUEST.kind(), PULL_REQUEST.item()), Account.APP))
                .isInstanceOf(Allowed.No.class);
    }

    /** One pull request of GitHub with its review comments, their reactions of the app and its threads. */
    private static final class ScriptedThread {
        private static final Pattern REPLIES = Pattern.compile("/repos/owner/repo/pulls/42/comments/(\\d+)/replies");
        private static final Pattern ONE = Pattern.compile("/repos/owner/repo/pulls/comments/(\\d+)");

        private final JsonMapper json = JsonMapper.builder().build();
        private final Map<Long, Map<String, @Nullable Object>> comments = new LinkedHashMap<>();
        private final Map<String, Map<String, @Nullable Object>> threads = new LinkedHashMap<>();
        final Set<String> reactions = new LinkedHashSet<>();
        final List<String> writes = new ArrayList<>();
        boolean loseNextAnswer;
        /** GitHub answers as if the repository were not there. */
        boolean hidden;

        boolean refuseNextMutation;

        @Nullable
        HttpStatus refuseNextWrite;

        private long nextId = 1000;

        void comment(long id, String body, @Nullable Long inReplyTo, String author) {
            Map<String, @Nullable Object> comment = new LinkedHashMap<>();
            comment.put("id", id);
            comment.put("node_id", "PRRC_" + id);
            comment.put("body", body);
            comment.put("in_reply_to_id", inReplyTo);
            comment.put("user", Map.of("type", author, "login", author.toLowerCase(Locale.ROOT)));
            comment.put("html_url", "https://github.com/owner/repo/pull/42#discussion_r" + id);
            comments.put(id, comment);
        }

        void thread(String id, long firstComment, boolean own) {
            Map<String, @Nullable Object> thread = new LinkedHashMap<>();
            thread.put("id", id);
            thread.put("isResolved", false);
            thread.put("resolvedBy", null);
            thread.put(
                    "comments",
                    Map.of(
                            "nodes",
                            List.of(Map.of("fullDatabaseId", Long.toString(firstComment), "viewerDidAuthor", own))));
            threads.put(id, thread);
        }

        String body(String id) {
            return String.valueOf(
                    Objects.requireNonNull(comments.get(Long.valueOf(id))).get("body"));
        }

        @Nullable
        Object inReplyTo(String id) {
            return Objects.requireNonNull(comments.get(Long.valueOf(id))).get("in_reply_to_id");
        }

        boolean has(String id) {
            return comments.containsKey(Long.valueOf(id));
        }

        void delete(String id) {
            comments.remove(Long.valueOf(id));
        }

        void resolveAsPerson(String thread) {
            var found = Objects.requireNonNull(threads.get(thread));
            found.put("isResolved", true);
            found.put("resolvedBy", Map.of("databaseId", 5));
        }

        boolean resolved(String thread) {
            return Boolean.TRUE.equals(
                    Objects.requireNonNull(threads.get(thread)).get("isResolved"));
        }

        Mono<ClientResponse> answer(ClientRequest request) {
            String path = request.url().getPath();
            HttpMethod method = request.method();
            if (path.equals("/graphql"))
                return body(request).map(body -> json(HttpStatus.OK, graphQl(json.readTree(body))));
            if (hidden)
                return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
            if (HttpMethod.GET.equals(method) && path.equals("/repos/owner/repo/pulls/42"))
                return Mono.just(json(HttpStatus.OK, Map.of("id", 42)));
            if (!HttpMethod.GET.equals(method)) {
                HttpStatus refusal = refuseNextWrite;
                refuseNextWrite = null;
                if (refusal != null)
                    return Mono.just(ClientResponse.create(refusal).build());
            }
            var replies = REPLIES.matcher(path);
            var one = ONE.matcher(path);
            if (HttpMethod.POST.equals(method) && replies.matches())
                return body(request).map(body -> {
                    writes.add("POST " + path);
                    long id = nextId++;
                    comment(id, json.readTree(body).path("body").asString(), Long.valueOf(replies.group(1)), "Bot");
                    return lost(json(HttpStatus.CREATED, comments.get(id)));
                });
            if (!one.matches())
                return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
            var comment = comments.get(Long.valueOf(one.group(1)));
            if (comment == null)
                return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
            if (HttpMethod.GET.equals(method)) return Mono.just(json(HttpStatus.OK, comment));
            if (HttpMethod.DELETE.equals(method)) {
                writes.add("DELETE " + path);
                comments.remove(Long.valueOf(one.group(1)));
                return Mono.just(
                        lost(ClientResponse.create(HttpStatus.NO_CONTENT).build()));
            }
            return body(request).map(body -> {
                writes.add("PATCH " + path);
                comment.put("body", json.readTree(body).path("body").asString());
                return lost(json(HttpStatus.OK, comment));
            });
        }

        private ClientResponse lost(ClientResponse answer) {
            if (!loseNextAnswer) return answer;
            loseNextAnswer = false;
            throw new IllegalStateException("connection reset after GitHub carried out the write");
        }

        private Object graphQl(JsonNode request) {
            String document = request.path("query").asString();
            JsonNode variables = request.path("variables");
            if (document.contains("query ActionThreads"))
                return data(Map.of(
                        "viewer",
                        Map.of("databaseId", 9),
                        "repository",
                        Map.of(
                                "pullRequest",
                                Map.of(
                                        "reviewThreads",
                                        Map.of(
                                                "pageInfo",
                                                Map.of("hasNextPage", false),
                                                "nodes",
                                                List.copyOf(threads.values()))))));
            String id = variables.path("id").asString();
            if (document.contains("query ActionComments")) {
                List<Map<String, Object>> found = comments.values().stream()
                        .map(comment -> Map.<String, Object>of(
                                "fullDatabaseId", String.valueOf(comment.get("id")),
                                "body", String.valueOf(comment.get("body")),
                                "viewerDidAuthor",
                                        String.valueOf(comment.get("user")).contains("Bot")))
                        .toList();
                return data(Map.of(
                        "node", Map.of("comments", Map.of("pageInfo", Map.of("hasNextPage", false), "nodes", found))));
            }
            if (document.contains("query ActionReactions")) {
                List<Map<String, Object>> groups = reactions.stream()
                        .filter(reaction -> reaction.startsWith(id + ":"))
                        .map(reaction -> Map.<String, Object>of(
                                "content", reaction.substring(id.length() + 1), "viewerHasReacted", true))
                        .toList();
                return data(Map.of("node", Map.of("reactionGroups", groups)));
            }
            String mutation =
                    List.of("addReaction", "removeReaction", "unresolveReviewThread", "resolveReviewThread").stream()
                            .filter(name -> document.contains("{" + name + "("))
                            .findFirst()
                            .orElseThrow();
            if (refuseNextMutation) {
                refuseNextMutation = false;
                Map<String, @Nullable Object> data = new LinkedHashMap<>();
                data.put(mutation, null);
                return Map.of(
                        "data", data, "errors", List.of(Map.of("message", "Forbidden", "path", List.of(mutation))));
            }
            writes.add(mutation);
            return switch (mutation) {
                case "addReaction", "removeReaction" -> {
                    String reaction = id + ":" + variables.path("content").asString();
                    if (mutation.equals("addReaction")) reactions.add(reaction);
                    else reactions.remove(reaction);
                    yield data(Map.of(mutation, Map.of("subject", Map.of("id", id))));
                }
                default -> {
                    var thread = Objects.requireNonNull(threads.get(id));
                    thread.put("isResolved", mutation.equals("resolveReviewThread"));
                    thread.put("resolvedBy", Map.of("databaseId", 9));
                    yield data(Map.of(mutation, Map.of("thread", Map.of("id", id))));
                }
            };
        }

        private static Map<String, Object> data(Map<String, Object> data) {
            return Map.of("data", data);
        }

        private ClientResponse json(HttpStatus status, @Nullable Object body) {
            return ClientResponse.create(status)
                    .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                    .body(json.writeValueAsString(body))
                    .build();
        }

        private static Mono<String> body(ClientRequest request) {
            var written = new MockClientHttpRequest(request.method(), request.url());
            return request.body()
                    .insert(written, new BodyInserter.Context() {
                        @Override
                        public List<HttpMessageWriter<?>> messageWriters() {
                            return ExchangeStrategies.withDefaults().messageWriters();
                        }

                        @Override
                        public Optional<ServerHttpRequest> serverRequest() {
                            return Optional.empty();
                        }

                        @Override
                        public Map<String, Object> hints() {
                            return Map.of();
                        }
                    })
                    .then(Mono.defer(written::getBodyAsString));
        }
    }
}
