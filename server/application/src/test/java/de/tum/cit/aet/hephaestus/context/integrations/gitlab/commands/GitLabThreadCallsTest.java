package de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Allowed;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Call;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Found;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Performed;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Target;
import de.tum.cit.aet.hephaestus.context.commands.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.context.commands.integrations.scm.RepositoryActions;
import de.tum.cit.aet.hephaestus.context.commands.integrations.scm.WorkCommentsFixture;
import de.tum.cit.aet.hephaestus.context.commands.spi.FollowedRepositories;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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

/** The actions of a session on a thread of GitLab, through the client of the application over a scripted GitLab. */
class GitLabThreadCallsTest extends BaseUnitTest {
    private static final String SERVER = "https://gitlab.example.test";
    private static final Target MERGE_REQUEST = new Target(1L, 5L, "scm.pull_request", "77#7");
    private static final String OURS = "a".repeat(40);
    private static final String THEIRS = "c".repeat(40);
    private static final String KEY = "act:v1:" + "a".repeat(40);
    private static final String LATER_KEY = "act:v1:" + "b".repeat(40);
    private static final long APP = 9;
    private static final long PERSON = 5;

    private final ScriptedMergeRequest gitLab = new ScriptedMergeRequest();
    private final ActiveConnections connections = mock(ActiveConnections.class);
    private final FollowedRepositories repositories = mock(FollowedRepositories.class);
    private GitLabActions actions;

    @BeforeEach
    void setUp() {
        lenient()
                .when(connections.findActive(1L, 5L))
                .thenReturn(Optional.of(ActiveConnectionFixtures.gitLab(5L, 41L, SERVER)));
        lenient().when(repositories.path(1L, 5L, 77L)).thenReturn(Optional.of("group/sub/project"));
        actions = new GitLabActions(
                new GitLabThreadCalls(
                        GitLabCallsFixture.answeredBy(1L, SERVER, "token", gitLab::answer),
                        new RepositoryActions(connections, repositories, Clock.systemUTC()),
                        EgressGuards.open()),
                WorkCommentsFixture.withoutWriters());
        gitLab.note(100, OURS, APP, "Why this lock?");
        gitLab.note(200, THEIRS, PERSON, "Please look here.");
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
                MERGE_REQUEST,
                key,
                Account.APP,
                null,
                inputs,
                inputs.containsKey("text") ? Map.of("text", "record." + key.charAt(7) + ".x") : Map.of());
    }

    private static Call reply(String text) {
        return call(KEY, Map.of("to", THEIRS, "text", text));
    }

    private String replied() {
        return ((Performed.Done) performer("REPLY").perform(reply("It protects the counter."))).nativeId();
    }

    @Test
    void shouldReplyInTheThreadAndFindTheReplyByItsKeyAfterALostAnswer() {
        gitLab.loseNextAnswer = true;
        Call reply = reply("It protects the counter.");

        assertThat(performer("REPLY").perform(reply)).isEqualTo(new Performed.Unknown());

        assertThat(performer("REPLY").find(reply)).isEqualTo(new Found.Present("1000"));
        assertThat(performer("REPLY").find(call(LATER_KEY, reply.inputs()))).isEqualTo(new Found.Absent());
        assertThat(gitLab.writes).containsExactly("POST /discussions/" + THEIRS + "/notes");
    }

    @Test
    void shouldNotRunAQuickActionThatTheTextOfTheModelNames() {
        String id = ((Performed.Done) performer("REPLY").perform(reply("/merge\n/approve\n/close"))).nativeId();

        assertThat(gitLab.body(id).lines())
                .noneMatch(line -> line.stripLeading().startsWith("/"));
    }

    @Test
    void shouldEditAndThenRemoveOnlyItsOwnNote() {
        String id = replied();
        assertThat(gitLab.body(id)).containsOnlyOnce(record(KEY));
        Call edit = call(LATER_KEY, Map.of("reply", id, "text", "It protects the queue."));

        assertThat(performer("EDIT_OWN").perform(edit)).isEqualTo(new Performed.Done(id));

        assertThat(gitLab.body(id))
                .startsWith("It protects the queue.")
                .containsOnlyOnce(record(LATER_KEY))
                .doesNotContain(record(KEY));
        assertThat(performer("EDIT_OWN").find(edit)).isEqualTo(new Found.Present(id));
        assertThat(performer("REPLY").find(reply("any"))).isEqualTo(new Found.Present(id));

        Call removal = call(LATER_KEY, Map.of("reply", id));
        assertThat(performer("REMOVE_OWN").find(removal)).isEqualTo(new Found.Absent());
        assertThat(performer("REMOVE_OWN").perform(removal)).isEqualTo(new Performed.Done(id));
        assertThat(performer("REMOVE_OWN").find(removal)).isEqualTo(new Found.Present(id));
        assertThat(gitLab.notes).containsOnlyKeys(100L, 200L);
    }

    @Test
    void shouldNotCallANoteRemovedWhenTheAccountLostItsAccess() {
        Call removal = call(LATER_KEY, Map.of("reply", replied()));
        gitLab.hidden = true;

        assertThatThrownBy(() -> performer("REMOVE_OWN").find(removal))
                .isInstanceOf(WebClientResponseException.NotFound.class);
        assertThat(performer("REMOVE_OWN").perform(removal)).isInstanceOf(Performed.Refused.class);
    }

    @Test
    void shouldReactOnceAndTakeTheReactionBack() {
        Call react = call(KEY, Map.of("to", "200", "content", "tada"));
        gitLab.award(200, 70, "tada", PERSON);
        assertThat(performer("REACT").find(react)).isEqualTo(new Found.Absent());

        assertThat(performer("REACT").perform(react)).isEqualTo(new Performed.Done("200:1000"));
        assertThat(performer("REACT").perform(react)).isEqualTo(new Performed.Done("200:1000"));

        assertThat(gitLab.writes).containsExactly("POST /notes/200/award_emoji");
        assertThat(performer("REACT").find(react)).isEqualTo(new Found.Present("200:1000"));
        Call unreact = call(LATER_KEY, Map.of("reaction", "200:1000"));
        assertThat(performer("UNREACT").find(unreact)).isEqualTo(new Found.Absent());
        assertThat(performer("UNREACT").perform(unreact)).isEqualTo(new Performed.Done("200:1000"));
        assertThat(performer("UNREACT").find(unreact)).isEqualTo(new Found.Present("200:1000"));
        assertThat(gitLab.awards).as("the reaction of the person stays").containsOnlyKeys(70L);
    }

    @Test
    void shouldResolveAndReopenOnlyWhatItStartedAndResolved() {
        Call own = call(KEY, Map.of("thread", OURS));
        assertThat(performer("RESOLVE").find(own)).isEqualTo(new Found.Absent());

        assertThat(performer("RESOLVE").perform(own)).isEqualTo(new Performed.Done(OURS));
        assertThat(performer("RESOLVE").find(own)).isEqualTo(new Found.Present(OURS));
        assertThat(performer("RESOLVE").perform(own)).isEqualTo(new Performed.Done(OURS));
        assertThat(gitLab.writes).containsExactly("PUT /discussions/" + OURS);
        assertThat(performer("REOPEN").perform(own)).isEqualTo(new Performed.Done(OURS));
        assertThat(performer("REOPEN").find(own)).isEqualTo(new Found.Present(OURS));

        gitLab.resolve(OURS, PERSON);
        assertThat(performer("REOPEN").perform(own))
                .isEqualTo(new Performed.Refused("Another account resolved the thread."));
        assertThat(performer("RESOLVE").perform(call(KEY, Map.of("thread", THEIRS))))
                .isEqualTo(new Performed.Refused("Another account started the thread."));
        assertThat(performer("RESOLVE").perform(call(KEY, Map.of("thread", "d".repeat(40)))))
                .isEqualTo(new Performed.Refused("The merge request has no such thread that can be resolved."));
    }

    @Test
    void shouldAllowOnlyAFollowedProjectOfTheNamedConnection() {
        var performer = performer("REPLY");

        assertThat(performer.allowed(MERGE_REQUEST, Account.APP)).isEqualTo(Allowed.YES);
        assertThat(performer.allowed(new Target(1L, 5L, MERGE_REQUEST.kind(), "78#7"), Account.APP))
                .isEqualTo(new Allowed.No("The workspace does not follow the repository."));
        assertThat(performer.allowed(new Target(2L, 5L, MERGE_REQUEST.kind(), MERGE_REQUEST.item()), Account.APP))
                .isEqualTo(new Allowed.No("The workspace has no such active connection to this tool."));
        assertThat(performer.allowed(new Target(1L, 5L, MERGE_REQUEST.kind(), "group/sub/project!7"), Account.APP))
                .isEqualTo(new Allowed.No("The key of the work is not valid."));
    }

    /** One merge request of GitLab with its notes, their reactions and the resolved state of its threads. */
    private static final class ScriptedMergeRequest {
        private static final String ROOT = "/api/v4/projects/group%2Fsub%2Fproject/merge_requests/7";
        private static final Pattern REPLIES = Pattern.compile("/discussions/([0-9a-f]{40})/notes");
        private static final Pattern THREAD = Pattern.compile("/discussions/([0-9a-f]{40})");
        private static final Pattern NOTE = Pattern.compile("/notes/(\\d+)");
        private static final Pattern AWARDS = Pattern.compile("/notes/(\\d+)/award_emoji");
        private static final Pattern AWARD = Pattern.compile("/notes/(\\d+)/award_emoji/(\\d+)");

        private final JsonMapper json = JsonMapper.builder().build();
        final Map<Long, Map<String, @Nullable Object>> notes = new LinkedHashMap<>();
        final Map<Long, Map<String, Object>> awards = new LinkedHashMap<>();
        final List<String> writes = new ArrayList<>();
        boolean loseNextAnswer;
        /** GitLab answers as if the project were not there. */
        boolean hidden;

        private long nextId = 1000;

        void note(long id, String discussion, long author, String body) {
            Map<String, @Nullable Object> note = new LinkedHashMap<>();
            note.put("id", id);
            note.put("discussion", discussion);
            note.put("author", Map.of("id", author));
            note.put("body", body);
            note.put("resolvable", true);
            note.put("resolved", false);
            note.put("resolved_by", null);
            notes.put(id, note);
        }

        void award(long note, long id, String name, long user) {
            awards.put(id, Map.of("id", id, "note", note, "name", name, "user", Map.of("id", user)));
        }

        void resolve(String discussion, long account) {
            for (var note : in(discussion)) {
                note.put("resolved", true);
                note.put("resolved_by", Map.of("id", account));
            }
        }

        String body(String id) {
            return String.valueOf(
                    Objects.requireNonNull(notes.get(Long.valueOf(id))).get("body"));
        }

        private List<Map<String, @Nullable Object>> in(String discussion) {
            return notes.values().stream()
                    .filter(note -> discussion.equals(note.get("discussion")))
                    .toList();
        }

        Mono<ClientResponse> answer(ClientRequest request) {
            String path = request.url().getRawPath();
            if (path.equals("/api/v4/user")) return Mono.just(json(HttpStatus.OK, Map.of("id", APP)));
            if (hidden || !path.startsWith(ROOT)) return missing();
            String below = path.substring(ROOT.length());
            if (below.isEmpty()) return Mono.just(json(HttpStatus.OK, Map.of("id", 77, "iid", 7)));
            if (HttpMethod.GET.equals(request.method())) return read(below);
            return body(request).map(body -> {
                writes.add(request.method() + " " + below);
                var answer = write(request.method(), below, body.isEmpty() ? json.nullNode() : json.readTree(body));
                if (!loseNextAnswer) return answer;
                loseNextAnswer = false;
                throw new IllegalStateException("connection reset after GitLab carried out the write");
            });
        }

        private Mono<ClientResponse> read(String below) {
            var thread = THREAD.matcher(below);
            if (thread.matches()) {
                var found = in(thread.group(1));
                return found.isEmpty()
                        ? missing()
                        : Mono.just(json(HttpStatus.OK, Map.of("id", thread.group(1), "notes", found)));
            }
            var list = AWARDS.matcher(below);
            if (list.matches())
                return Mono.just(json(
                        HttpStatus.OK,
                        awards.values().stream()
                                .filter(award -> list.group(1).equals(String.valueOf(award.get("note"))))
                                .toList()));
            var note = NOTE.matcher(below);
            var award = AWARD.matcher(below);
            Object found = note.matches()
                    ? notes.get(Long.valueOf(note.group(1)))
                    : award.matches() ? awards.get(Long.valueOf(award.group(2))) : null;
            return found == null ? missing() : Mono.just(json(HttpStatus.OK, found));
        }

        private ClientResponse write(HttpMethod method, String below, JsonNode body) {
            var replies = REPLIES.matcher(below);
            if (replies.matches()) {
                long id = nextId++;
                note(id, replies.group(1), APP, body.path("body").asString());
                return json(HttpStatus.CREATED, notes.get(id));
            }
            var thread = THREAD.matcher(below);
            if (thread.matches()) {
                resolve(thread.group(1), APP);
                if (!body.path("resolved").asBoolean())
                    for (var note : in(thread.group(1))) {
                        note.put("resolved", false);
                        note.put("resolved_by", null);
                    }
                return json(HttpStatus.OK, Map.of("id", thread.group(1)));
            }
            var list = AWARDS.matcher(below);
            if (list.matches()) {
                long id = nextId++;
                award(Long.parseLong(list.group(1)), id, body.path("name").asString(), APP);
                return json(HttpStatus.CREATED, awards.get(id));
            }
            var award = AWARD.matcher(below);
            if (award.matches()) {
                awards.remove(Long.valueOf(award.group(2)));
                return ClientResponse.create(HttpStatus.NO_CONTENT).build();
            }
            var note = NOTE.matcher(below);
            if (!note.matches())
                return ClientResponse.create(HttpStatus.NOT_FOUND).build();
            long id = Long.parseLong(note.group(1));
            if (HttpMethod.DELETE.equals(method)) {
                notes.remove(id);
                return ClientResponse.create(HttpStatus.NO_CONTENT).build();
            }
            Objects.requireNonNull(notes.get(id)).put("body", body.path("body").asString());
            return json(HttpStatus.OK, notes.get(id));
        }

        private static Mono<ClientResponse> missing() {
            return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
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
                    .then(Mono.defer(() -> written.getBodyAsString().defaultIfEmpty("")));
        }
    }
}
