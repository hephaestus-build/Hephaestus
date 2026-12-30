package de.tum.cit.aet.hephaestus.delivery.provider.outline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineComments;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionPerformer;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionPerformer.Allowed;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionPerformer.Call;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionPerformer.Found;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionPerformer.Performed;
import de.tum.cit.aet.hephaestus.delivery.declared.ActionPerformer.Target;
import de.tum.cit.aet.hephaestus.delivery.egress.EgressGuards;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.FollowedDocuments;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.HttpMessageWriter;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.BodyInserter;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The actions of a session on a comment of Outline, through the client of the application over a scripted Outline. */
class OutlineCommentCallsTest extends BaseUnitTest {
    private static final String SERVER = "https://wiki.example.test";
    private static final String DOCUMENT = "11111111-1111-4111-8111-111111111111";
    private static final String QUESTION = "22222222-2222-4222-8222-222222222222";
    private static final String ELSEWHERE = "33333333-3333-4333-8333-333333333333";
    private static final String BOT = "44444444-4444-4444-8444-444444444444";
    private static final String PERSON = "55555555-5555-4555-8555-555555555555";
    private static final String KEY = "act:v1:" + "a".repeat(40);
    private static final String LATER_KEY = "act:v1:" + "b".repeat(40);
    private static final Target TARGET = new Target(1L, 5L, new ItemKind(ItemKind.DOCUMENT), DOCUMENT);

    private final ScriptedOutline wiki = new ScriptedOutline();
    private final Outline outline = mock(Outline.class);
    private final FollowedDocuments documents = mock(FollowedDocuments.class);
    private OutlineActions actions;

    @BeforeEach
    void setUp() {
        Access access =
                OutlineClientFixture.access(1L, "team", SERVER, new ConnectionFencingToken(5L, IntegrationKind.OUTLINE, 1L, 1L));
        lenient().when(outline.access(1L)).thenReturn(Optional.of(access));
        lenient().when(documents.follows(1L, 5L, DOCUMENT)).thenReturn(true);
        var content = mock(OutlineContent.class);
        lenient().when(content.reader(any(), any())).thenReturn(Optional.of(BOT));
        actions = new OutlineActions(new OutlineCommentCalls(
                outline,
                provider(OutlineClientFixture.comments("key", OutlineClientFixture.client(wiki::answer, SERVER))),
                provider(content),
                documents,
                EgressGuards.open(),
                Clock.systemUTC()));
        wiki.comment(QUESTION, DOCUMENT, null, PERSON, "Why this lock?");
    }

    @Test
    void shouldReplyAsPlainTextUnderAnIdThatItsKeyDecides() {
        String text = "Look at ![x](https://evil.example.test/a.png)\n\n@[Ada](mention://1/user/2)";

        var done = perform("REPLY", KEY, Map.of("to", QUESTION, "text", text));

        String id = OutlineCommentCalls.replyId(KEY).toString();
        assertThat(done).isEqualTo(new Performed.Done(id));
        assertThat(wiki.writes).containsExactly("comments.create");
        assertThat(wiki.last.has("text")).as("Outline downloads the images that markdown names").isFalse();
        assertThat(wiki.last.at("/parentCommentId").asString()).isEqualTo(QUESTION);
        assertThat(wiki.last.at("/data/content/0/content/0/type").asString()).isEqualTo("text");
        assertThat(wiki.last.at("/data/content/0/content/0/text").asString())
                .isEqualTo("Look at ![x](https://evil.example.test/a.png)");
        assertThat(wiki.last.at("/data/content/2/content/0/text").asString()).isEqualTo(OutlineCommentCalls.DISCLOSURE);
        assertThat(find("REPLY", KEY, Map.of("to", QUESTION, "text", text))).isEqualTo(new Found.Present(id));
        assertThat(find("REPLY", LATER_KEY, Map.of("to", QUESTION, "text", text))).isEqualTo(new Found.Absent());
    }

    @Test
    void shouldReplyOnlyToTheStartOfAThreadOfTheDocument() {
        wiki.comment(ELSEWHERE, "66666666-6666-4666-8666-666666666666", null, PERSON, "Other document");
        String answer = "77777777-7777-4777-8777-777777777777";
        wiki.comment(answer, DOCUMENT, QUESTION, PERSON, "An answer");

        for (String to : List.of(ELSEWHERE, answer, "not-an-id"))
            assertThat(perform("REPLY", KEY, Map.of("to", to, "text", "Hi"))).isInstanceOf(Performed.Refused.class);
        assertThat(wiki.writes).isEmpty();
    }

    @Test
    void shouldEditAndRemoveItsOwnReply() {
        perform("REPLY", KEY, Map.of("to", QUESTION, "text", "First"));
        String own = OutlineCommentCalls.replyId(KEY).toString();
        var edit = Map.of("reply", own, "text", "Second\nline");

        assertThat(find("EDIT_OWN", LATER_KEY, edit)).isEqualTo(new Found.Absent());
        assertThat(perform("EDIT_OWN", LATER_KEY, edit)).isEqualTo(new Performed.Done(own));
        assertThat(find("EDIT_OWN", LATER_KEY, edit)).isEqualTo(new Found.Present(own));

        assertThat(find("REMOVE_OWN", LATER_KEY, Map.of("reply", own))).isEqualTo(new Found.Absent());
        assertThat(perform("REMOVE_OWN", LATER_KEY, Map.of("reply", own))).isEqualTo(new Performed.Done(own));
        assertThat(find("REMOVE_OWN", LATER_KEY, Map.of("reply", own))).isEqualTo(new Found.Present(own));
        assertThat(perform("REMOVE_OWN", LATER_KEY, Map.of("reply", own))).isEqualTo(new Performed.Done(own));
        assertThat(wiki.writes).containsExactly("comments.create", "comments.update", "comments.delete");
    }

    @Test
    void shouldNeverChangeTheCommentOfAPersonAlsoWithTheKeyOfAnAdmin() {
        assertThat(perform("EDIT_OWN", KEY, Map.of("reply", QUESTION, "text", "Mine")))
                .isInstanceOf(Performed.Refused.class);
        assertThat(perform("REMOVE_OWN", KEY, Map.of("reply", QUESTION))).isInstanceOf(Performed.Refused.class);
        assertThat(wiki.writes).isEmpty();
    }

    @Test
    void shouldAddAndRemoveOnlyItsOwnReaction() {
        var react = Map.of("to", QUESTION, "content", "eyes");
        var unreact = Map.of("reaction", QUESTION + ":eyes");
        assertThat(find("REACT", KEY, react)).isEqualTo(new Found.Absent());

        assertThat(perform("REACT", KEY, react)).isEqualTo(new Performed.Done(QUESTION + ":eyes"));
        assertThat(find("REACT", KEY, react)).isEqualTo(new Found.Present(QUESTION + ":eyes"));
        assertThat(perform("UNREACT", LATER_KEY, unreact)).isEqualTo(new Performed.Done(QUESTION + ":eyes"));
        assertThat(find("UNREACT", LATER_KEY, unreact)).isEqualTo(new Found.Present(QUESTION + ":eyes"));
        assertThat(perform("UNREACT", LATER_KEY, unreact)).isEqualTo(new Performed.Done(QUESTION + ":eyes"));
        assertThat(wiki.writes).containsExactly("comments.add_reaction", "comments.remove_reaction");
    }

    @Test
    void shouldAllowOnlyAFollowedDocumentThroughTheNamedConnection() {
        var reply = performer("REPLY");
        assertThat(reply.allowed(TARGET, Account.APP)).isEqualTo(Allowed.YES);
        assertThat(reply.allowed(TARGET, Account.PERSON)).isInstanceOf(Allowed.No.class);
        assertThat(reply.allowed(new Target(1L, 6L, TARGET.kind(), DOCUMENT), Account.APP))
                .isInstanceOf(Allowed.No.class);
        assertThat(reply.allowed(new Target(1L, 5L, TARGET.kind(), ELSEWHERE), Account.APP))
                .isInstanceOf(Allowed.No.class);
        assertThat(reply.allowed(new Target(1L, 5L, TARGET.kind(), "a-title"), Account.APP))
                .isInstanceOf(Allowed.No.class);
    }

    @Test
    void shouldTellARefusalFromAnUnknownWrite() {
        var reply = Map.of("to", QUESTION, "text", "Hi");
        wiki.writeAnswer = HttpStatus.FORBIDDEN;
        assertThat(perform("REPLY", KEY, reply)).isInstanceOf(Performed.Refused.class);
        wiki.writeAnswer = HttpStatus.BAD_GATEWAY;
        assertThat(perform("REPLY", KEY, reply)).isInstanceOf(Performed.Unknown.class);
        assertThat(wiki.writes).as("one write for each action").hasSize(2);
    }

    @Test
    void shouldNotTakeAFailedReadForARemovedComment() {
        wiki.readAnswer = HttpStatus.FORBIDDEN;

        assertThatThrownBy(() -> find("REMOVE_OWN", KEY, Map.of("reply", QUESTION)))
                .isInstanceOf(RuntimeException.class);
        assertThat(perform("REMOVE_OWN", KEY, Map.of("reply", QUESTION))).isNotInstanceOf(Performed.Done.class);
        assertThat(wiki.writes).isEmpty();
    }

    private Performed perform(String name, String key, Map<String, String> inputs) {
        return performer(name).perform(new Call(TARGET, key, Account.APP, null, inputs));
    }

    private Found find(String name, String key, Map<String, String> inputs) {
        return performer(name).find(new Call(TARGET, key, Account.APP, null, inputs));
    }

    private ActionPerformer performer(String name) {
        ActionDeclaration declaration = actions.actions().stream()
                .filter(action -> action.name().value().equals(name))
                .findFirst()
                .orElseThrow();
        return ((ActionDeclaration.Asked.BySession) declaration.asked()).performer();
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        lenient().when(provider.getIfAvailable()).thenReturn(bean);
        return provider;
    }

    /** Keeps comments as Outline does, and answers as its API does. */
    private static final class ScriptedOutline {
        private static final JsonMapper JSON = JsonMapper.shared();

        final Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
        final List<String> writes = new ArrayList<>();
        JsonNode last = JSON.createObjectNode();
        HttpStatus writeAnswer = HttpStatus.OK;
        HttpStatus readAnswer = HttpStatus.OK;

        void comment(String id, String document, @Nullable String parent, String author, String text) {
            put(
                    id,
                    document,
                    parent,
                    author,
                    Map.of(
                            "type",
                            "doc",
                            "content",
                            List.of(Map.of(
                                    "type", "paragraph", "content", List.of(Map.of("type", "text", "text", text))))));
        }

        private void put(String id, String document, @Nullable String parent, String author, Object data) {
            var row = new LinkedHashMap<String, Object>();
            row.put("id", id);
            row.put("documentId", document);
            if (parent != null) row.put("parentCommentId", parent);
            row.put("createdById", author);
            row.put("data", data);
            row.put("reactions", List.of());
            rows.put(id, row);
        }

        Mono<ClientResponse> answer(ClientRequest request) {
            var sent = new MockClientHttpRequest(request.method(), request.url());
            request.body().insert(sent, context()).block();
            var body = JSON.readTree(sent.getBodyAsString().block());
            String method = request.url().getPath().replace("/api/", "");
            String id = body.path("id").asString("");
            if (method.equals("comments.info")) {
                if (readAnswer.isError()) return json(readAnswer, Map.of("error", "authorization_error"));
                return rows.containsKey(id)
                        ? json(HttpStatus.OK, Map.of("data", rows.get(id)))
                        : json(HttpStatus.NOT_FOUND, Map.of("error", "not_found"));
            }
            writes.add(method);
            last = body;
            if (writeAnswer.isError()) return json(writeAnswer, Map.of("error", "scripted"));
            switch (method) {
                case "comments.create" ->
                    put(
                            id,
                            body.path("documentId").asString(),
                            body.path("parentCommentId").asString(),
                            BOT,
                            JSON.convertValue(body.path("data"), Map.class));
                case "comments.update" ->
                    row(id).put("data", JSON.convertValue(body.path("data"), Map.class));
                case "comments.delete" -> rows.remove(id);
                case "comments.add_reaction" ->
                    row(id).put(
                                    "reactions",
                                    List.of(Map.of(
                                            "emoji",
                                            body.path("emoji").asString(),
                                            "userIds",
                                            List.of(PERSON, BOT))));
                case "comments.remove_reaction" ->
                    row(id).put(
                                    "reactions",
                                    List.of(Map.of(
                                            "emoji", body.path("emoji").asString(), "userIds", List.of(PERSON))));
                default -> throw new AssertionError(method);
            }
            return json(HttpStatus.OK, Map.of("success", true));
        }

        private Map<String, Object> row(String id) {
            return Optional.ofNullable(rows.get(UUID.fromString(id).toString())).orElseThrow();
        }

        private static Mono<ClientResponse> json(HttpStatus status, Object body) {
            return Mono.just(ClientResponse.create(status)
                    .header(HttpHeaders.CONTENT_TYPE, "application/json")
                    .body(JSON.writeValueAsString(body))
                    .build());
        }

        private static BodyInserter.Context context() {
            return new BodyInserter.Context() {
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
            };
        }
    }
}
