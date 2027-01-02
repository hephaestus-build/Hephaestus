package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.About;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Part;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.PartRef;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartList;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ReadingContract;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Transport;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.connections.integrations.UnconfirmedAction;
import de.tum.cit.aet.hephaestus.context.connections.integrations.calls.ProviderLimits;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.ListingContract;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaApi.Node;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaCatalog;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.client.FigmaTransport;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class FigmaCourseTest implements ListingContract {
    static final String NODE = """
            {"version":"41","nodes":{"6:7":{"document":{"id":"6:7","type":"FRAME","name":"Pay",
            "children":[{"id":"6:8","type":"TEXT","characters":"Save card"},
            {"id":"6:9","type":"INSTANCE","componentId":"8:1","name":"Continue"}]},
            "components":{"8:1":{"name":"Button"}}}}}
            """;
    static final String IMAGE = """
            {"images":{"6:7":"https://figma-alpha-api.s3.us-west-2.amazonaws.com/images/render"}}
            """;
    static final String PNG =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=";
    private static final Node FRAME = new Node("abc123", "6:7", "41");
    private static final ItemParts.Address FILE = ItemParts.Address.item("figma.file", "9");
    private static final ItemParts.Address COMMENTS = FILE.parts(PartType.COMMENT);
    private static final ItemParts.Address QUESTION_PART = FILE.part(PartType.COMMENT, "101");
    private static final ItemParts.Kind KIND = Objects.requireNonNull(
            new FigmaRead(mock(), mock(), mock(), mock()).kinds().get(FILE.kind()));
    private final List<ClientRequest> calls = new ArrayList<>();
    private final ArrayDeque<ClientResponse> replies = new ArrayDeque<>();
    private final JsonMapper json = JsonMapper.builder().build();
    private final FigmaTransport api = new FigmaTransport(
            WebClient.builder().exchangeFunction(request -> {
                calls.add(request);
                return Mono.just(replies.removeFirst());
            }),
            new ProviderLimits(Clock.systemUTC()),
            Clock.systemUTC(),
            json);

    private void answer(String body) {
        replies.add(ClientResponse.create(HttpStatus.OK).body(body).build());
    }

    private ConnectionClient connected() {
        answer("{\"id\":\"writer\"}");
        return connected(Instant.MAX);
    }

    private ConnectionClient connected(Instant expires) {
        var receiver = new Receiver(1, 2);
        var transport = api.bind(
                receiver,
                3,
                FigmaApi.ORIGIN,
                "writer",
                new ConnectionVersion(1, 1),
                Optional.of(new OAuthToken(UUID.randomUUID(), "test", "renew", expires)),
                ConnectionPurpose.WORK);
        return new ConnectionClient(receiver, transport, FigmaApi.READS);
    }

    /** Figma can answer a token that it does not accept with 403. Then only the address tells what it refused. */
    @Test
    void tellsARefusedTokenFromARefusedFile() {
        var client = connected();
        replies.add(ClientResponse.create(HttpStatus.FORBIDDEN).build());
        assertRefused(() -> client.send(FigmaApi.META, "abc123"), false);
        replies.add(ClientResponse.create(HttpStatus.UNAUTHORIZED).build());
        assertRefused(() -> client.send(FigmaApi.META, "abc123"), true);
        replies.add(ClientResponse.create(HttpStatus.FORBIDDEN).build());
        assertRefused(() -> connected(Instant.MAX), true);
        assertRefused(() -> connected(Instant.EPOCH), true);
    }

    private static void assertRefused(ThrowingCallable call, boolean credential) {
        assertThatThrownBy(call).isInstanceOfSatisfying(FigmaApi.Failure.class, failure -> {
            assertThat(failure.reason()).isEqualTo(FigmaApi.Reason.REFUSED);
            assertThat(failure.ofCredential()).isEqualTo(credential);
        });
    }

    @Test
    void shouldReadTheLinkedFrameAndRenewOnlyTheExpiredImage() {
        var client = connected();
        var link = FigmaFileLink.parse(URI.create("https://www.figma.com/design/abc123/Payment?node-id=6-7"))
                .orElseThrow();
        assertThat(link.node()).contains("6:7");
        answer(NODE);
        answer(IMAGE);
        replies.add(ClientResponse.create(HttpStatus.FORBIDDEN).build());
        answer(IMAGE);
        replies.add(ClientResponse.create(HttpStatus.OK)
                .body(Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(
                        Base64.getDecoder().decode(PNG))))
                .build());
        var opened =
                FigmaFileContent.inside(client, new Node(link.key(), link.node().orElseThrow(), "41"));
        var frame = new PartRef(PartType.NODE, "6:7");
        assertThat(opened)
                .extracting(Part::ref)
                .startsWith(frame)
                .extracting(PartRef::partKey)
                .containsExactly("6:7", "6:8", "6:9");
        assertThat(opened).extracting(Part::version).containsOnly("41");
        assertThat(opened).extracting(Part::content).containsExactly("Pay", "Save card", "Continue");
        assertThat(opened).extracting(Part::parent).containsExactly(null, frame, frame);
        assertThat(opened.get(0).fields()).containsExactly(Map.entry("type", "FRAME"));
        assertThat(opened.get(2).fields())
                .containsEntry("type", "INSTANCE")
                .containsEntry("component", "8:1")
                .containsEntry("componentName", "Button");
        assertThat(client.send(FigmaApi.IMAGE, FRAME))
                .containsExactly(Base64.getDecoder().decode(PNG));
        assertThat(calls).hasSize(6);
        for (var call : calls) {
            assertThat(call.method().name()).isEqualTo("GET");
            assertThat(call.headers().containsHeader(HttpHeaders.AUTHORIZATION))
                    .isEqualTo("api.figma.com".equals(call.url().getHost()));
            if (call.url().getQuery() != null) assertThat(call.url().getQuery()).contains("version=41");
        }
    }

    @Test
    void refusesForeignRenderHostsAndRedirects() {
        var client = connected();
        answer(IMAGE.replace("figma-alpha-api.s3.us-west-2.amazonaws.com", "figma.com.example"));
        assertThatThrownBy(() -> client.send(FigmaApi.IMAGE, FRAME)).isInstanceOf(FigmaApi.Failure.class);
        assertThat(calls).hasSize(2);
        answer(IMAGE);
        replies.add(ClientResponse.create(HttpStatus.FOUND)
                .header("Location", "https://other.example/image")
                .build());
        assertThatThrownBy(() -> client.send(FigmaApi.IMAGE, FRAME)).isInstanceOf(FigmaApi.Failure.class);
        assertThat(calls).hasSize(4);
    }

    @Test
    void shouldNeverSubstituteAnotherFrameOrVersion() {
        var client = connected();
        for (String response : List.of(
                NODE.replace("41", "42"),
                NODE.replace("6:7", "9:9"),
                "{\"version\":\"41\",\"nodes\":{\"6:7\":null}}")) {
            answer(response);
            assertThatThrownBy(() -> FigmaFileContent.inside(client, FRAME)).isInstanceOf(FigmaApi.Failure.class);
        }
        assertThat(calls).hasSize(4);
    }

    @Test
    void shouldNotInferAbsenceFromAnOversizedPictureOrALimit() {
        var client = connected();
        replies.add(ClientResponse.create(HttpStatus.valueOf(413)).build());
        assertThatThrownBy(() -> client.send(FigmaApi.IMAGE, FRAME))
                .isInstanceOfSatisfying(
                        FigmaApi.Failure.class,
                        failure -> assertThat(FigmaFileContent.gap(failure)).isEqualTo(Gap.TOO_LARGE));
        replies.add(ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", "90")
                .build());
        for (int i = 0; i < 2; i++)
            assertThatThrownBy(() -> client.send(FigmaApi.FILE, "abc123"))
                    .isInstanceOf(ProviderReply.ThrottleException.class);
        assertThat(calls)
                .extracting(request -> request.url().getPath())
                .containsExactly("/v1/me", "/v1/images/abc123", "/v1/files/abc123");
    }

    @Test
    void shouldKeepFigJamNotesAndConnectorEndpointsInOrder() {
        var file = json.readTree("""
                {"version":"7","document":{"type":"DOCUMENT","id":"0:0","children":[
                {"type":"CANVAS","id":"1:2","children":[{"type":"SECTION","id":"2:3","children":[
                {"type":"STICKY","id":"3:4","characters":"Wait for delivery"},
                {"type":"CONNECTOR","id":"4:5","connectorStart":{"endpointNodeId":"3:4"},
                "connectorEnd":{"endpointNodeId":"5:6"},"characters":"Then"},
                {"type":"STICKY","id":"5:6","characters":"Confirm receipt"}]}]}]}}
                """);
        var parts = FigmaFileContent.nodes(file).parts();
        assertThat(parts).extracting(Part::partKey).containsExactly("1:2", "2:3", "3:4", "4:5", "5:6");
        assertThat(parts).extracting(Part::version).containsOnly("7");
        assertThat(parts)
                .extracting(Part::parent)
                .containsExactly(
                        null,
                        new PartRef(PartType.NODE, "1:2"),
                        new PartRef(PartType.NODE, "2:3"),
                        new PartRef(PartType.NODE, "2:3"),
                        new PartRef(PartType.NODE, "2:3"));
        assertThat(parts.get(0).fields()).containsEntry("type", "CANVAS");
        assertThat(parts).extracting(Part::content).containsSubsequence("Wait for delivery", "Then", "Confirm receipt");
        assertThat(parts.get(3).fields())
                .containsEntry("type", "CONNECTOR")
                .containsEntry("from", "3:4")
                .containsEntry("to", "5:6");
    }

    @Test
    void shouldRejectAmbiguousLinks() {
        for (String url : List.of(
                "https://www.figma.com.evil.example/design/abc123/Pay",
                "https://www.figma.com/design/abc123/Pay?node-id=6-7&node-id=9-9",
                "https://www.figma.com/design/abc123/Pay?node-id=../oops",
                "https://www.figma.com/design/abc123/Pay?node-id="))
            assertThat(FigmaFileLink.parse(URI.create(url))).isEmpty();
    }

    static final String ROOT = """
            {"file_key":"abc123","id":"100","user":{"id":"writer","handle":"Reviewer"},
            "created_at":"2026-03-05T13:00:00Z","message":"The button hides the saved card.",
            "client_meta":{"node_id":"6:7","node_offset":{"x":0,"y":0}}}
            """;
    static final String QUESTION = """
            {"file_key":"abc123","id":"101","parent_id":"100","user":{"id":"author","handle":"Sam"},
            "created_at":"2026-03-05T13:02:00Z","message":"Which button?"}
            """;

    @Test
    void describesTheCanvasRegionAndNeverUsesAnIdForAMissingHandle() {
        var note = json.readTree(ROOT.replace("\"handle\":\"Reviewer\"", "\"handle\":null")
                .replace(
                        "\"node_id\":\"6:7\",\"node_offset\":{\"x\":0,\"y\":0}",
                        "\"x\":-5,\"y\":7,\"region_width\":30,\"region_height\":20"));
        var content = ReadingContract.answer(
                KIND,
                COMMENTS,
                new FigmaFileComments(1, List.of(note)).parts(FILE).open(COMMENTS));
        var part = content.value().parts().getFirst();
        assertThat(part.content()).isEqualTo("The button hides the saved card.");
        assertThat(part.about())
                .as("a comment on an empty spot of the canvas is about no part")
                .isNull();
        assertThat(FigmaFileController.FigmaPartDTO.from(part).content())
                .startsWith("2026-03-05T13:00:00Z")
                .doesNotContain("writer");
        assertThat(part.by())
                .isNotNull()
                .satisfies(author -> assertThat(author.name()).isNull());
        assertThat(content.writers()).extracting(writer -> writer.subject()).containsExactly("writer");
    }

    @Test
    void shouldKeepVersionAuthorsOnTheVersionAndNeverDisplayTheirId() {
        var client = connected();
        var file = new FigmaFileRepository.Selected(
                "9", "abc123", "Checkout", "figma", "41", UUID.randomUUID(), true, "file:abc123");
        answer("""
                {"versions":[
                {"id":"41","user":{"id":"writer","handle":"Sam"},"created_at":"2026-03-05T13:00:00Z","label":"Checkout","description":"Saved cards"},
                {"id":"40","user":{"id":"other"},"created_at":"2026-03-04T13:00:00Z"}]}
                """);
        var history = FigmaRead.versions(client, file);
        assertThat(history.gap()).isEmpty();
        assertThat(history.value().parts()).as("a saved version is no part").isEmpty();
        assertThat(history.value().versions().orElseThrow())
                .extracting(
                        ItemContent.Version::id,
                        ItemContent.Version::authorName,
                        ItemContent.Version::name,
                        ItemContent.Version::time)
                .containsExactly(
                        tuple("41", "Sam", "Checkout Saved cards", Instant.parse("2026-03-05T13:00:00Z")),
                        tuple("40", null, null, Instant.parse("2026-03-04T13:00:00Z")));
        assertThat(history.writers())
                .extracting(writer -> writer.subject())
                .containsExactlyInAnyOrder("writer", "other");
    }

    private JsonNode body(ClientRequest request) {
        var http = new MockClientHttpRequest(request.method(), request.url());
        request.writeTo(http, ExchangeStrategies.withDefaults()).block();
        return json.readTree(http.getBodyAsString().blockOptional().orElseThrow());
    }

    private UnconfirmedAction<?> action(
            ActionDispatcher dispatcher, ConnectionClient client, String name, ActionInput input) {
        var state = new Integration.State(new ProviderVersion("41"), "workspace", "", "");
        return new UnconfirmedAction<>(
                client.principal(),
                name,
                "delivery",
                "marker",
                dispatcher.declaration(name).target(input, state));
    }

    @Test
    void shouldPinFeedbackAndAnswerTheAuthorOnTheSameFrame() {
        var client = connected();
        var actions = FigmaActions.declarations((owner, item) ->
                Optional.of("abc123").filter(key -> owner.equals(client.principal()) && item.equals("9")));
        var dispatcher = new ActionDispatcher(actions, key -> Optional.empty());
        var writes = new ArrayList<String>();
        var post = action(
                dispatcher,
                client,
                "comment",
                new ActionInput.Comment(
                        new ActionInput.Address("9", Optional.empty()),
                        Optional.of("6:7"),
                        "The button hides the saved card."));
        answer(NODE);
        answer(ROOT);
        assertThat(dispatcher.perform(post, client, writes::add))
                .isEqualTo(new ActionHandler.Performed(List.of(new ActionHandler.Location("100", "6:7"))));
        var pin = body(calls.getLast());
        assertThat(pin.at("/client_meta/node_id").asString()).isEqualTo("6:7");
        assertThat(pin.at("/client_meta/node_offset/x").asInt()).isZero();
        assertThat(pin.has("comment_id")).isFalse();
        String conversation = "{\"comments\":[" + QUESTION + "," + ROOT + "]}";
        answer(conversation);
        var comments = FigmaFileComments.read(client, "abc123");
        var thread = ReadingContract.answer(
                KIND, COMMENTS, comments.thread("100").parts(FILE).open(COMMENTS));
        var objection =
                ReadingContract.answer(KIND, QUESTION_PART, comments.parts(FILE).open(QUESTION_PART));
        var unrelated = new FigmaFileComments(
                comments.server(),
                List.of(
                        comments.get("100").orElseThrow(),
                        comments.get("101").orElseThrow(),
                        json.readTree(ROOT.replace("100", "200"))));
        assertThat(unrelated.parts(FILE).open(QUESTION_PART))
                .as("another thread does not change the version of this comment")
                .isEqualTo(objection);
        assertThat(objection.value().parts()).extracting(Part::partKey).containsExactly("101");
        assertThat(comments.messages("9").messages())
                .extracting(ItemParts.Posted::thread, ItemParts.Posted::id, ItemParts.Posted::text)
                .containsExactlyInAnyOrder(
                        tuple("100", "101", "Which button?"), tuple("100", "100", "The button hides the saved card."));
        var resolved =
                json.readTree(ROOT.replace("\"message\"", "\"resolved_at\":\"2026-03-05T14:00:00Z\",\"message\""));
        assertThat(new FigmaFileComments(1, List.of(resolved, json.readTree(QUESTION)))
                        .messages("9")
                        .messages())
                .hasSize(2)
                .allMatch(ItemParts.Posted::resolved);
        assertThat(objection.value().parts().getFirst().about())
                .as("a reply is about the node and the point of its thread")
                .isEqualTo(new About(
                        new PartRef(PartType.NODE, "6:7"), Optional.of(Location.point(0, 0)), Optional.empty()));
        assertThat(objection.value().parts().getFirst().parent()).isEqualTo(new PartRef(PartType.COMMENT, "100"));
        assertThat(objection.writers()).hasSize(1);
        assertThat(thread.writers()).hasSize(2);
        assertThat(thread.value().parts()).extracting(Part::partKey).containsExactly("100", "101");
        var question = thread.value().parts().getLast();
        assertThat(question.content()).as("only the words of the comment").isEqualTo("Which button?");
        assertThat(question.about())
                .as("the list names the same place as the single comment")
                .isEqualTo(objection.value().parts().getFirst().about());
        assertThat(FigmaFileController.FigmaPartDTO.from(question).content())
                .startsWith("Sam · 2026-03-05T13:02:00Z ")
                .containsOnlyOnce("Sam");
        assertThat(FigmaFileController.FigmaPartDTO.from(question).parent()).isEqualTo("100");
        assertThat(FigmaFileController.FigmaPartDTO.from(question).fields()).containsEntry(PartList.THREAD, "100");
        assertThat(question.by()).isNotNull().satisfies(author -> {
            assertThat(author.writer().subject()).isEqualTo("author");
            assertThat(author.name()).isEqualTo("Sam");
            assertThat(author.time()).isEqualTo(Instant.parse("2026-03-05T13:02:00Z"));
        });
        assertThat(question.version()).isNotBlank();
        var reply = action(
                dispatcher,
                client,
                "reply",
                new ActionInput.Reply(new ActionInput.Address("9", Optional.of("100")), "Continue."));
        answer(conversation);
        answer(QUESTION.replace("101", "102").replace("author", "writer").replace("Which button?", "Continue."));
        assertThat(dispatcher.perform(reply, client, writes::add))
                .isEqualTo(new ActionHandler.Performed(List.of(new ActionHandler.Location("102", "100"))));
        var response = body(calls.getLast());
        assertThat(response.path("comment_id").asString()).isEqualTo("100");
        assertThat(response.path("message").asString()).isEqualTo("Continue.");
        assertThat(response.has("client_meta")).isFalse();
        assertThat(writes).containsExactly("figma.comment", "figma.reply");
        assertThat(dispatcher.find(reply, client)).isEqualTo(UnconfirmedAction.Resolution.Unresolved.UNKNOWN);
        assertThat(calls).hasSize(6);
    }

    @Test
    void shouldRefuseWithdrawalOrADeletedFrameBeforeTheWriteFence() {
        var client = connected();
        var dispatcher = new ActionDispatcher(
                FigmaActions.declarations((owner, item) -> Optional.of("abc123").filter(key -> item.equals("9"))),
                key -> Optional.empty());
        var writes = new ArrayList<String>();
        answer("{\"nodes\":{\"6:7\":null}}");
        for (String id : List.of("8", "9")) {
            var post = action(
                    dispatcher,
                    client,
                    "comment",
                    new ActionInput.Comment(
                            new ActionInput.Address(id, Optional.empty()), Optional.of("6:7"), "Check this frame."));
            assertThat(dispatcher.perform(post, client, writes::add)).isEqualTo(ActionHandler.Failure.REFUSED);
        }
        assertThat(writes).isEmpty();
        assertThat(calls).hasSize(2);
    }

    @Test
    void shouldNotStartAWriteWhenTheTransportRefusesTheGrant() {
        var transport = mock(Transport.class);
        when(transport.principal()).thenReturn(new Principal(1, 2, 3, "figma", "writer", "writer"));
        when(transport.read(FigmaApi.NODE, FRAME)).thenReturn(json.readTree(NODE));
        when(transport.change(eq(FigmaApi.COMMENT), any())).thenThrow(new SecurityException("Grant changed"));
        var client = new ConnectionClient(new Receiver(1, 2), transport, FigmaApi.READS);
        var dispatcher = new ActionDispatcher(
                FigmaActions.declarations((owner, item) -> Optional.of("abc123")), key -> Optional.empty());
        var post = action(
                dispatcher,
                client,
                "comment",
                new ActionInput.Comment(
                        new ActionInput.Address("9", Optional.empty()), Optional.of("6:7"), "Check this frame."));
        var writes = new ArrayList<String>();
        assertThatThrownBy(() -> dispatcher.perform(post, client, writes::add))
                .isInstanceOf(SecurityException.class)
                .hasMessage("Grant changed");
        assertThat(writes).isEmpty();
    }

    @Test
    void shouldPreserveTheQuestionWhileOnlyOurAcknowledgementChanges() {
        var client = connected();
        String conversation = "{\"comments\":[" + ROOT + ","
                + QUESTION.replace("\"message\":", "\"reactions\":[],\"message\":") + "]}";
        String reaction = """
                [{"user":{"id":"writer"},"emoji":":eyes:"}]
                """;
        answer(conversation);
        var original = FigmaFileComments.read(client, "abc123").parts(FILE).open(QUESTION_PART);
        answer(conversation.replace("[]", reaction));
        var acknowledged = FigmaFileComments.read(client, "abc123").parts(FILE).open(QUESTION_PART);
        assertThat(acknowledged).isEqualTo(original);
        answer(conversation.replace("[]", reaction.replace("writer", "other")));
        var other = FigmaFileComments.read(client, "abc123").parts(FILE).open(QUESTION_PART);
        assertThat(other).isInstanceOfSatisfying(ItemParts.Content.class, changed -> {
            assertThat(changed.value().version())
                    .isNotEqualTo(((ItemParts.Content) original).value().version());
            assertThat(changed.value().parts().getFirst().fields()).containsEntry("reactions", ":eyes:");
            assertThat(changed.writers()).extracting(writer -> writer.subject()).contains("other");
        });

        var dispatcher = new ActionDispatcher(
                FigmaActions.declarations((owner, item) -> Optional.of("abc123")), key -> Optional.empty());
        var address = new ActionInput.Address("9", Optional.of("100"));
        var react = action(
                dispatcher,
                client,
                "react",
                new ActionInput.React(address, new ActionHandler.Location("101", "100"), "eyes"));
        answer(conversation.replace("[]", reaction));
        var writes = new ArrayList<String>();
        assertThat(dispatcher.perform(react, client, writes::add)).isEqualTo(ActionHandler.Failure.REFUSED);
        assertThat(writes).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"eyes,:eyes:", ":+1::skin-tone-2:,:+1::skin-tone-2:"})
    void shouldWithdrawOnlyTheRecordedReactionOnTheOriginalMessage(String emoji, String expected) {
        var client = connected();
        var actions =
                FigmaActions.declarations((owner, item) -> Optional.of("abc123").filter(key -> item.equals("9")));
        var receipt = new AtomicReference<ActionDispatcher.Recorded>();
        var dispatcher = new ActionDispatcher(actions, key -> Optional.ofNullable(receipt.get()));
        var address = new ActionInput.Address("9", Optional.of("100"));
        var react = action(
                dispatcher,
                client,
                "react",
                new ActionInput.React(address, new ActionHandler.Location("101", "100"), emoji));
        var writes = new ArrayList<String>();
        answer("{\"comments\":[" + ROOT + "," + QUESTION + "]}");
        answer("{}");
        var result = dispatcher.perform(react, client, writes::add);
        assertThat(result).isInstanceOf(ActionHandler.Performed.class);
        assertThat(calls.getLast().url().getPath()).isEqualTo("/v1/files/abc123/comments/101/reactions");
        assertThat(body(calls.getLast()).path("emoji").asString()).isEqualTo(expected);
        receipt.set(new ActionDispatcher.Recorded(
                client.principal(), react.kind(), react.deliveryId(), "9", address.thread(), (ActionHandler.Performed)
                        result));
        var remove = action(dispatcher, client, "react", new ActionInput.Remove(address, react.deliveryId()));
        answer("{}");
        assertThat(dispatcher.undo(remove, client, writes::add)).isEqualTo(ActionHandler.UndoResult.UNDONE);
        var deletion = calls.getLast();
        assertThat(deletion.method().name()).isEqualTo("DELETE");
        assertThat(deletion.url().getPath()).isEqualTo("/v1/files/abc123/comments/101/reactions");
        if (expected.contains("+")) assertThat(deletion.url().getRawQuery()).contains("%2B");
        assertThat(deletion.url().getQuery()).isEqualTo("emoji=" + expected);
        assertThat(writes).containsExactly("figma.react", "figma.remove_reaction");
    }

    @Test
    void shouldStopOnForeignCommentsAndPreserveAnOversizedFileAsAGap() {
        var client = connected();
        answer("{\"comments\":[" + ROOT.replace("abc123", "wrong") + "]}");
        assertThatThrownBy(() -> FigmaFileComments.read(client, "abc123")).isInstanceOf(FigmaApi.Failure.class);
        replies.add(ClientResponse.create(HttpStatus.valueOf(413)).build());
        assertThatThrownBy(() -> client.send(FigmaApi.FILE, "abc123"))
                .isInstanceOfSatisfying(
                        FigmaApi.Failure.class,
                        failure -> assertThat(FigmaFileContent.gap(failure)).isEqualTo(Gap.TOO_LARGE));
        assertThat(calls).hasSize(3);
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    public String unlistedCopy() {
        return "folder:987/moved";
    }

    @Override
    public Set<String> removedCopies(Answer response) {
        var client = connected();
        var rows = mock(FigmaSelectionRepository.class);
        var selection = UUID.randomUUID();
        String scope = "folder:987";
        var file = new FigmaCatalog.File(scope, "moved", "Old", "figma", "41", Instant.EPOCH);
        when(rows.selected(client.receiver())).thenReturn(Map.of(selection, scope));
        when(rows.stored(client.receiver()))
                .thenReturn(List.of(new FigmaSelectionRepository.Row(selection.toString(), 1, file)));
        var removed = new HashSet<String>();
        when(rows.removal(any(), eq(selection), any())).thenAnswer(call -> {
            removed.add(call.getArgument(2, SyncRun.ConfirmedRemoval.class).id());
            return Optional.empty();
        });
        var sync = new FigmaSync(rows, mock(), mock(), mock(), mock(), mock());
        var transactions = new SyncRun.Transactions() {
            @Override
            public <R> R commit(ConnectionVersion version, Supplier<R> change) {
                return change.get();
            }
        };
        var run = new SyncRun<FigmaCatalog.File, FigmaCatalog.Listing>(
                client,
                new ConnectionVersion(1, 1),
                transactions,
                SyncRun.Pass.FULL,
                mock(),
                kind -> sync.coverage(client.receiver(), kind));
        String folder = """
                {"name":"Checkout","files":[{"key":"abc123"}]}
                """;
        answer(folder);
        answer("""
                {"file":{"name":"Pay","editorType":"figma","version":"41","last_touched_at":"2027-01-01T10:00:00Z"}}
                """);
        // A missing file requires a second, complete answer about its folder.
        switch (response) {
            case COMPLETE -> answer(folder);
            case INCOMPLETE -> answer("{\"name\":\"Checkout\"}");
            case SLOW ->
                replies.add(ClientResponse.create(HttpStatus.GATEWAY_TIMEOUT).build());
            case LIMITED ->
                replies.add(ClientResponse.create(HttpStatus.TOO_MANY_REQUESTS)
                        .header("Retry-After", "90")
                        .build());
        }
        switch (response) {
            case COMPLETE -> sync.sync(run);
            case LIMITED -> {
                assertThatThrownBy(() -> sync.sync(run)).isInstanceOf(ProviderReply.ThrottleException.class);
                assertThat(api.limitOf(client.principal().team()))
                        .hasValueSatisfying(limit -> assertThat(limit.throttledUntil())
                                .isAfter(Instant.now().plusSeconds(60)));
                assertThat(api.limitOf("another account")).isEmpty();
            }
            case INCOMPLETE, SLOW -> assertThatThrownBy(() -> sync.sync(run)).isInstanceOf(FigmaApi.Failure.class);
        }
        assertThat(replies).isEmpty();
        return removed;
    }

    @Test
    void shouldRecheckTheFolderBeforeFollowingAFileAfterAMissedMove() {
        var client = connected();
        answer("""
                {"name":"Checkout","files":[{"key":"abc123"}]}
                """);
        var metadata = """
                {"file":{"name":"Pay","editorType":"figma","version":"41","last_touched_at":"2027-01-01T10:00:00Z"}}
                """;
        answer(metadata);
        var page = client.send(
                FigmaApi.LIST,
                new SyncRun.FullPageRequest(
                        "figma.file",
                        new SyncRun.ListKey(UUID.randomUUID().toString(), "folder:987"),
                        Optional.empty()));
        assertThat(page.ids()).containsExactly("folder:987/abc123");
        assertThat(page.content().name()).contains("Checkout");
        assertThat(page.content().files())
                .extracting(FigmaCatalog.File::version)
                .containsExactly("41");
        answer("""
                {"name":"Checkout","files":[]}
                """);
        assertThat(client.send(FigmaApi.RECHECK, page.ids().getFirst()))
                .isEqualTo(new SyncRun.Gone<FigmaCatalog.File>("folder:987/abc123"));
        assertThat(calls)
                .extracting(request -> request.url().getPath())
                .containsExactly("/v1/me", "/v2/folders/987/files", "/v1/files/abc123/meta", "/v2/folders/987/files");
        replies.add(ClientResponse.create(HttpStatus.FORBIDDEN).build());
        assertThatThrownBy(() -> client.send(FigmaApi.RECHECK, page.ids().getFirst()))
                .isInstanceOfSatisfying(
                        FigmaApi.Failure.class,
                        failure -> assertThat(failure.reason()).isEqualTo(FigmaApi.Reason.REFUSED));
    }
}
