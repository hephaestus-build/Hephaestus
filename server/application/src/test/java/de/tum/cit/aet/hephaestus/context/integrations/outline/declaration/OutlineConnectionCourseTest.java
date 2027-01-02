package de.tum.cit.aet.hephaestus.context.integrations.outline.declaration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Performed;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.UndoResult;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Actor;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply.ThrottleException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.UnconfirmedAction;
import de.tum.cit.aet.hephaestus.context.connections.integrations.UnconfirmedAction.Resolution;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.ActionsContract;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookEvents.Payload;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineDocumentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.OutlineHandlers;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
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

class OutlineConnectionCourseTest extends BaseUnitTest implements ActionsContract {
    private static final String SERVER = "https://wiki.example.test";
    private static final String DOCUMENT = "11111111-1111-4111-8111-111111111111";
    private static final String QUESTION = "22222222-2222-4222-8222-222222222222";
    private static final String ELSEWHERE = "33333333-3333-4333-8333-333333333333";
    private static final String BOT = "44444444-4444-4444-8444-444444444444";
    private static final String PERSON = "55555555-5555-4555-8555-555555555555";
    private static final String KEY = "act:v1:" + "a".repeat(40);
    private static final String LATER_KEY = "act:v1:" + "b".repeat(40);
    private static final ActionInput.Address THREAD = new ActionInput.Address("17", Optional.of(QUESTION));
    private final ScriptedOutline wiki = new ScriptedOutline();
    private final OutlineDocumentRepository documents = mock(OutlineDocumentRepository.class);
    private final Outline source = mock();
    private final OutlineDocumentSyncService sync = mock();
    private final Integration<?, ?, Payload, ?> integration = OutlineTestIntegration.declared(source, sync, documents);
    private final Map<String, ActionDispatcher.Recorded> receipts = new LinkedHashMap<>();
    private final ActionDispatcher dispatcher =
            new ActionDispatcher(integration.actions(), key -> Optional.ofNullable(receipts.get(key)));
    private ConnectionClient client;

    private ConnectionClient connect(String team) {
        var receiver = new Receiver(1, 5);
        var transport = OutlineClientFixture.transport(OutlineClientFixture.client(wiki::answer, SERVER));
        return new ConnectionClient(
                receiver,
                transport.bind(
                        receiver,
                        3,
                        URI.create(SERVER),
                        team,
                        new ConnectionVersion(1, 1),
                        Optional.of(new BearerToken("key", null)),
                        ConnectionPurpose.WORK),
                integration.connect().reads());
    }

    @BeforeEach
    void setUp() {
        lenient().when(documents.selectedDocument(1, 5, 3, 17)).thenReturn(Optional.of(DOCUMENT));
        wiki.comment(QUESTION, DOCUMENT, null, PERSON, "Why this lock?");
        client = connect("team");
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public Ground ground() {
        wiki.comment(QUESTION, DOCUMENT, null, BOT, "Is this safe?");
        return new Ground(
                client,
                integration.actions(),
                "3",
                new ActionInput.Address("17", Optional.empty()),
                "passage",
                THREAD,
                new Location(QUESTION, DOCUMENT),
                Optional.empty());
    }

    @Override
    public List<String> shown() {
        return wiki.rows.values().stream()
                .filter(row -> BOT.equals(row.get("createdById")))
                .map(row -> row.get("data") + " resolved " + row.get("resolvedAt") + " reacted "
                        + String.valueOf(row.get("reactions")).contains(BOT))
                .toList();
    }

    private UnconfirmedAction<ActionHandler.Target> action(String name, String key, ActionInput input) {
        var act = dispatcher.declaration(name);
        var target = act.target(input, new State(new ProviderVersion("1"), "team", "question", "open"));
        return new UnconfirmedAction<>(client.principal(), act.binding().name(), key, key, target);
    }

    private UnconfirmedAction<ActionHandler.Target> reply() {
        return action(
                "reply",
                KEY,
                new ActionInput.Reply(
                        THREAD, "Look at ![x](https://evil.example.test/a.png)\n\n@[Ada](mention://1/user/2)"));
    }

    private Performed send(UnconfirmedAction<ActionHandler.Target> action) {
        var result = (Performed) dispatcher.perform(action, client, operation -> {});
        receipts.put(
                action.deliveryId(),
                new ActionDispatcher.Recorded(
                        client.principal(),
                        action.kind(),
                        action.deliveryId(),
                        action.target().item(),
                        action.target().thread(),
                        result));
        return result;
    }

    @Test
    void checksTheConnectionAndRechecksTheNativeAudienceAndDiscussionBeforeReplying() {
        when(documents.matchesCurrent(1, 5, DOCUMENT, "collection", 3)).thenReturn(true);
        assertThat(integration.connect().inspect(client).subject()).isEqualTo(BOT);
        var original = integration.current(client, "17", Optional.of(QUESTION)).orElseThrow();
        assertThat(original.version()).isEqualTo(new ProviderVersion("3"));
        assertThat(original.threadState()).isEqualTo("open");
        assertThat(wiki.writes).isEmpty();
        send(reply());
        var answered = integration.current(client, "17", Optional.of(QUESTION)).orElseThrow();
        assertThat(answered.lastMessage()).isNotEqualTo(original.lastMessage());
        assertThat(answered.audience()).isEqualTo(original.audience());
        wiki.users = List.of();
        assertThat(integration.current(client, "17", Optional.of(QUESTION))).isEmpty();
        assertThat(wiki.writes).containsExactly("comments.create");
    }

    @Test
    void aVerifiedQuestionStartsOneTurnAndAnOlderDocumentUpdateStartsNone() {
        var proof = mock(Event.Connection.class);
        var grant = OutlineClientFixture.access(
                1, "team", SERVER, new ConnectionFencingToken(5, IntegrationKind.OUTLINE, 1, 1));
        when(source.delivery(proof)).thenReturn(grant);
        when(source.accepts(grant, Outline.Check.CURRENT)).thenReturn(true);
        when(documents.matchesCurrent(1, 5, DOCUMENT, "collection", 3)).thenReturn(true);
        var clients = mock(ConnectionClients.class);
        var receiver = new Receiver(1, 5);
        when(clients.open(receiver)).thenReturn(client);
        var routing = mock(EventRouter.Routing.class);
        when(routing.facts(any(), eq(client.principal()), any()))
                .thenReturn(new EventRouter.Facts(
                        true,
                        true,
                        Optional.empty(),
                        false,
                        false,
                        false,
                        false,
                        Optional.empty(),
                        Set.of(),
                        Set.of()));
        var readers = mock(ItemReaders.class);
        PartReads<?> shared = mock();
        var body = ItemParts.Address.item("outline.document", "17").at("3");
        var address = body.now().part(PartType.COMMENT, QUESTION);
        when(readers.shared(1, 5, "outline.document", "17")).thenReturn(new ItemReaders.Destination(shared, body));
        when(shared.open(address))
                .thenReturn(new ItemParts.Content(
                        new ItemContent(
                                "17",
                                "discussion",
                                List.of(new ItemContent.Part(
                                        PartType.COMMENT,
                                        QUESTION,
                                        "discussion",
                                        ItemContent.Format.TEXT,
                                        "Why this lock?"))),
                        Set.of(),
                        Optional.empty()));
        var handler = OutlineHandlers.observing(integration, routing, clients, source, sync, documents, readers);
        wiki.row(QUESTION)
                .put(
                        "data",
                        Map.of(
                                "type",
                                "doc",
                                "content",
                                List.of(Map.of(
                                        "type",
                                        "paragraph",
                                        "content",
                                        List.of(
                                                Map.of(
                                                        "type",
                                                        "mention",
                                                        "attrs",
                                                        Map.of("type", "user", "modelId", BOT)),
                                                Map.of("type", "text", "text", "Why this lock?"))))));
        when(documents.observed(1, 5, DOCUMENT, QUESTION))
                .thenReturn(Optional.of(
                        new OutlineDocumentRepository.Observed(17, 3, PERSON, PERSON, null, null, "Why this lock?")));
        var steps = mock(EventSteps.class);
        when(steps.eventId()).thenReturn(123L);
        when(steps.claimEvent()).thenReturn(true, false);
        var question =
                new Event("outline", "document", 1L, Instant.now(), """
                    {"event":"comments.create","payload":{"id":"%s","model":{"documentId":"%s"}}}
                    """.formatted(QUESTION, DOCUMENT), proof, 5L);
        handler.handle(question, steps);
        handler.handle(question, steps);
        when(documents.observed(1, 5, DOCUMENT, DOCUMENT))
                .thenReturn(Optional.of(new OutlineDocumentRepository.Observed(17, 3, PERSON, null, null, null, null)));
        handler.handle(
                new Event("outline", "document", 1L, Instant.now(), """
                    {"event":"documents.update","payload":{"id":"%s","model":{"revision":2}}}
                    """.formatted(DOCUMENT), proof, 5L),
                mock(EventSteps.class));
        var routed = ArgumentCaptor.forClass(EventRouter.Route.class);
        verify(routing).apply(routed.capture(), eq(client.principal()), any());
        var route = routed.getValue();
        assertThat(route.effect()).isEqualTo(EventRouter.Effect.TURN);
        assertThat(route.to()).isEqualTo(EventRouter.Destination.SHARED);
        assertThat(route.source().event().thread()).contains(QUESTION);
        assertThat(route.source().event().version()).contains(new ProviderVersion("3"));
        assertThat(route.source().event().messageAddress()).contains(address.at("discussion"));
        assertThat(wiki.writes).isEmpty();
    }

    private static final String REPLY = "66666666-6666-4666-8666-666666666666";
    private static final ItemParts.Address OPENED =
            ItemParts.Address.item("outline.document", "17").part(PartType.COMMENT, REPLY);
    private final ConnectionClients clients = mock(ConnectionClients.class);
    private final ItemReaders readers = mock(ItemReaders.class);

    @Mock
    private PartReads<?> shared;

    private Optional<OutlineWebhookEvents.Delivery> observe(String event, String id, String model) {
        var grant = OutlineClientFixture.access(
                1, "team", SERVER, new ConnectionFencingToken(5, IntegrationKind.OUTLINE, 1, 1));
        return OutlineHandlers.refreshed(
                        documents, clients, readers, grant, JsonMapper.shared().readTree("""
                        {"event":"%s","payload":{"id":"%s","model":%s}}
                        """.formatted(
                                        event, id, model)))
                .map(OutlineWebhookEvents.Delivery.class::cast);
    }

    /** A reply of a person to {@code parentAuthor}, in Outline and in the stored document, which the session can open. */
    private OutlineDocumentRepository.Observed storedReply(String parentAuthor) {
        wiki.comment(REPLY, DOCUMENT, QUESTION, PERSON, "Since March.");
        var stored =
                new OutlineDocumentRepository.Observed(17, 3, PERSON, PERSON, QUESTION, parentAuthor, "Since March.");
        lenient().when(documents.observed(1, 5, DOCUMENT, REPLY)).thenReturn(Optional.of(stored));
        lenient().when(clients.open(new Receiver(1, 5))).thenReturn(client);
        lenient()
                .when(readers.shared(1, 5, "outline.document", "17"))
                .thenReturn(new ItemReaders.Destination(
                        shared, ItemParts.Address.item("outline.document", "17").at("3")));
        lenient().when(shared.open(OPENED)).thenReturn(opened(Optional.empty()));
        return stored;
    }

    private static ItemParts.Content opened(Optional<ItemParts.Gap> gap) {
        return new ItemParts.Content(
                new ItemContent(
                        "17",
                        "discussion",
                        List.of(new ItemContent.Part(
                                PartType.COMMENT, REPLY, "discussion", ItemContent.Format.TEXT, "Since March."))),
                Set.of(),
                gap);
    }

    private static String replyModel() {
        return """
                {"documentId":"%s","parentCommentId":"%s"}""".formatted(DOCUMENT, QUESTION);
    }

    @Test
    void shouldNameTheWriterAndWhomANewReplyAnswers() {
        storedReply(BOT);
        assertThat(observe("comments.create", REPLY, replyModel())).hasValueSatisfying(delivery -> {
            assertThat(delivery.itemId()).isEqualTo(17);
            assertThat(delivery.subject()).contains(PERSON);
            assertThat(delivery.actor()).isEqualTo(Actor.PERSON);
            assertThat(delivery.address()).isEqualTo(Address.REPLY_TO_US);
            assertThat(delivery.messageAddress()).contains(OPENED.at("discussion"));
        });

        storedReply(PERSON);
        assertThat(observe("comments.create", REPLY, replyModel()))
                .hasValueSatisfying(delivery -> assertThat(delivery.address()).isEqualTo(Address.SHARED));
        // An edit asks nobody again.
        storedReply(BOT);
        assertThat(observe("comments.update", REPLY, replyModel())).hasValueSatisfying(delivery -> {
            assertThat(delivery.subject()).isEmpty();
            assertThat(delivery.actor()).isEqualTo(Actor.UNKNOWN);
            assertThat(delivery.address()).isEqualTo(Address.SHARED);
        });
    }

    @Test
    void shouldIgnoreACommentThatOutlineNoLongerHasAsStored() {
        storedReply(BOT);
        assertThat(observe("comments.create", REPLY, """
                {"documentId":"%s"}""".formatted(DOCUMENT)))
                .as("the event names another parent")
                .isEmpty();

        wiki.comment(REPLY, DOCUMENT, QUESTION, PERSON, "Since April.");
        assertThat(observe("comments.create", REPLY, replyModel())).as("text").isEmpty();
        wiki.comment(REPLY, DOCUMENT, QUESTION, BOT, "Since March.");
        assertThat(observe("comments.create", REPLY, replyModel())).as("writer").isEmpty();
        wiki.comment(REPLY, DOCUMENT, ELSEWHERE, PERSON, "Since March.");
        assertThat(observe("comments.create", REPLY, replyModel())).as("parent").isEmpty();
        wiki.comment(REPLY, ELSEWHERE, QUESTION, PERSON, "Since March.");
        assertThat(observe("comments.create", REPLY, replyModel()))
                .as("document")
                .isEmpty();
        wiki.rows.remove(REPLY);
        assertThat(observe("comments.create", REPLY, replyModel()))
                .as("deleted")
                .isEmpty();
    }

    @Test
    void shouldIgnoreACommentThatTheSharedSessionCannotOpen() {
        storedReply(BOT);
        when(shared.open(OPENED)).thenReturn(ItemParts.Gap.UNAVAILABLE);
        assertThat(observe("comments.create", REPLY, replyModel())).isEmpty();
        when(shared.open(OPENED)).thenReturn(opened(Optional.of(ItemParts.Gap.UNAVAILABLE)));
        assertThat(observe("comments.create", REPLY, replyModel())).isEmpty();
        when(readers.shared(1, 5, "outline.document", "17")).thenThrow(new SecurityException("refused"));
        assertThat(observe("comments.create", REPLY, replyModel())).isEmpty();
    }

    @Test
    void shouldIgnoreACommentWhoseDocumentChangesDuringTheRead() {
        var stored = storedReply(BOT);
        when(documents.observed(1, 5, DOCUMENT, REPLY))
                .thenReturn(Optional.of(stored))
                .thenReturn(Optional.of(
                        new OutlineDocumentRepository.Observed(17, 4, PERSON, PERSON, QUESTION, BOT, "Since March.")));
        assertThat(observe("comments.create", REPLY, replyModel())).isEmpty();
    }

    @Test
    void shouldReportADeletedCommentOnlyOnceItIsGone() {
        var stored = storedReply(BOT);
        assertThat(observe("comments.delete", REPLY, replyModel())).isEmpty();
        when(documents.observed(1, 5, DOCUMENT, REPLY))
                .thenReturn(Optional.of(new OutlineDocumentRepository.Observed(
                        stored.itemId(), stored.revision(), PERSON, null, null, null, null)));
        assertThat(observe("comments.delete", REPLY, replyModel())).hasValueSatisfying(delivery -> {
            assertThat(delivery.actor()).isEqualTo(Actor.UNKNOWN);
            assertThat(delivery.messageAddress()).isEmpty();
        });
        // An edit of a comment that this document does not hold says nothing.
        assertThat(observe("comments.update", REPLY, replyModel())).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "documents.update, true",
        "documents.publish, true",
        "documents.title_change, true",
        "documents.restore, true",
        "documents.unarchive, true",
        "documents.archive, false",
        "documents.move, false"
    })
    void shouldNameTheEditorOnlyForAnEventThatAnEditorCauses(String event, boolean named) {
        when(documents.observed(1, 5, DOCUMENT, DOCUMENT))
                .thenReturn(Optional.of(new OutlineDocumentRepository.Observed(17, 3, PERSON, null, null, null, null)));
        assertThat(observe(event, DOCUMENT, "{\"revision\":3}")).hasValueSatisfying(delivery -> {
            assertThat(delivery.revision()).isEqualTo(3);
            assertThat(delivery.subject()).isEqualTo(named ? Optional.of(PERSON) : Optional.empty());
            assertThat(delivery.actor()).isEqualTo(named ? Actor.PERSON : Actor.UNKNOWN);
        });
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"{}", "{\"revision\":2}", "{\"revision\":\"3\"}", "{\"revision\":3.5}", "{\"revision\":1e30}"})
    void shouldIgnoreADocumentEventOfAnotherRevision(String model) {
        when(documents.observed(1, 5, DOCUMENT, DOCUMENT))
                .thenReturn(Optional.of(new OutlineDocumentRepository.Observed(17, 3, PERSON, null, null, null, null)));
        assertThat(observe("documents.update", DOCUMENT, model)).isEmpty();
    }

    @Test
    void shouldReadNoDocumentForAnEventThatNamesNone() {
        assertThat(observe("documents.add_user", DOCUMENT, "{\"revision\":3}")).isEmpty();
        assertThat(observe("collections.update", DOCUMENT, "{}")).isEmpty();
        assertThat(observe("documents.update", "", "{\"revision\":3}")).isEmpty();
        assertThat(observe("comments.create", REPLY, "{}")).isEmpty();
        verify(documents, never()).observed(anyLong(), anyLong(), any(), any());

        // The document is not selected, or its readers changed.
        assertThat(observe("documents.update", DOCUMENT, "{\"revision\":3}")).isEmpty();
    }

    @Test
    void aDeletedOrHiddenDocumentHasNoCurrentConversation() {
        wiki.documentAnswer = HttpStatus.FORBIDDEN;
        assertThat(integration.current(client, "17", Optional.of(QUESTION))).isEmpty();
        wiki.documentAnswer = HttpStatus.NOT_FOUND;
        assertThat(integration.current(client, "17", Optional.of(QUESTION))).isEmpty();
        assertThat(wiki.writes).isEmpty();
    }

    @Test
    void aRateLimitDefersTheReadWithoutSendingAnything() {
        wiki.documentAnswer = HttpStatus.TOO_MANY_REQUESTS;
        assertThatThrownBy(() -> integration.current(client, "17", Optional.of(QUESTION)))
                .isInstanceOf(ThrottleException.class);
        assertThat(wiki.writes).isEmpty();
    }

    @Test
    void shouldCorrectItsOwnAnchoredComment() {
        var item = new ActionInput.Address("17", Optional.empty());
        var original = send(action("comment", KEY, new ActionInput.Comment(item, Optional.of("passage"), "Why?")));
        var location = original.locations().getFirst();
        var binding = (ActionHandler.ReversibleAction<?>)
                dispatcher.declaration("comment").binding();
        assertThat(binding.handler().preview(client, item, location)).contains("Why?");
        assertThat(send(action("edit", LATER_KEY, new ActionInput.Edit(item, KEY, location, "The lock moved."))))
                .isEqualTo(original);
        assertThat(binding.handler().preview(client, item, location)).contains("The lock moved.");
        assertThat(wiki.writes).containsExactly("comments.create", "comments.update");
    }

    @Test
    void shouldReadBackCorrectAndRemoveTheSameReply() {
        var answer = reply();
        var result = send(answer);
        assertThat(wiki.last.has("text")).isFalse();
        assertThat(wiki.last.path("parentCommentId").asString()).isEqualTo(QUESTION);
        assertThat(wiki.last.at("/data/content/2/content/0/text").asString()).contains("AI-generated");
        assertThat(dispatcher.find(answer, client)).isEqualTo(new Resolution.Confirmed(result));
        var edit = action(
                "edit",
                LATER_KEY,
                new ActionInput.Edit(THREAD, KEY, result.locations().getFirst(), "The lock moved."));
        assertThat(send(edit)).isEqualTo(result);
        assertThat(dispatcher.find(edit, client)).isEqualTo(new Resolution.Confirmed(result));
        assertThat(dispatcher.undo(answer, client, operation -> {})).isEqualTo(UndoResult.UNDONE);
        assertThat(dispatcher.find(answer, client)).isEqualTo(Resolution.Unresolved.UNKNOWN);
        assertThat(wiki.writes).containsExactly("comments.create", "comments.update", "comments.delete");
    }

    @Test
    void shouldNotRestoreAReplyDeletedByThePerson() {
        var answer = reply();
        wiki.rows.remove(send(answer).locations().getFirst().object());
        assertThat(dispatcher.find(answer, client)).isEqualTo(Resolution.Unresolved.UNKNOWN);
        assertThat(wiki.writes).containsExactly("comments.create");
    }

    @Test
    void shouldNotChangeAnotherAuthorsCommentEvenWithAnAdminKey() {
        var answer = reply();
        var location = send(answer).locations().getFirst();
        wiki.row(location.object()).put("createdById", PERSON);
        assertThat(dispatcher.perform(
                        action("edit", LATER_KEY, new ActionInput.Edit(THREAD, KEY, location, "Mine")),
                        client,
                        op -> {}))
                .isEqualTo(ActionHandler.Failure.REFUSED);
        assertThat(dispatcher.undo(answer, client, op -> {})).isEqualTo(UndoResult.REFUSED);
        assertThat(wiki.writes).containsExactly("comments.create");
    }

    @Test
    void shouldRequireTheSelectedDocumentAndTheRootComment() {
        wiki.comment(QUESTION, ELSEWHERE, null, PERSON, "Elsewhere");
        assertThat(dispatcher.perform(reply(), client, op -> {})).isEqualTo(ActionHandler.Failure.REFUSED);
        wiki.comment(QUESTION, DOCUMENT, ELSEWHERE, PERSON, "Nested");
        assertThat(dispatcher.perform(reply(), client, op -> {})).isEqualTo(ActionHandler.Failure.REFUSED);
        lenient().when(documents.selectedDocument(1, 5, 3, 17)).thenReturn(Optional.empty());
        assertThat(dispatcher.perform(reply(), client, op -> {})).isEqualTo(ActionHandler.Failure.REFUSED);
        assertThat(wiki.writes).isEmpty();
    }

    @Test
    void shouldRequireTheRightTeam() {
        assertThatThrownBy(() -> connect("other")).isInstanceOf(SecurityException.class);
        assertThat(wiki.writes).isEmpty();
    }

    @Test
    void shouldAnchorOnlyAtAUniquePassage() {
        var item = new ActionInput.Address("17", Optional.empty());
        var ambiguous = action("comment", KEY, new ActionInput.Comment(item, Optional.of("Same."), "Why?"));
        assertThat(dispatcher.perform(ambiguous, client, op -> {})).isEqualTo(ActionHandler.Failure.REFUSED);
        send(action("comment", LATER_KEY, new ActionInput.Comment(item, Optional.of("passage"), "Why?")));
        assertThat(wiki.last.path("anchorText").asString()).isEqualTo("passage");
        assertThat(wiki.last.path("anchorPrefix").asString()).isEqualTo("One ");
        assertThat(wiki.writes).containsExactly("comments.create");
    }

    @Test
    void shouldRemoveOnlyItsOwnReaction() {
        var mark = action("react", KEY, new ActionInput.React(THREAD, new Location(QUESTION, DOCUMENT), "eyes"));
        send(mark);
        assertThat(dispatcher.perform(mark, client, op -> {})).isEqualTo(ActionHandler.Failure.REFUSED);
        assertThat(dispatcher.undo(mark, client, op -> {})).isEqualTo(UndoResult.UNDONE);
        assertThat(wiki.writes).containsExactly("comments.add_reaction", "comments.remove_reaction");
    }

    @Test
    void shouldNotResolveOrReopenAnotherAuthorsThread() {
        wiki.comment(QUESTION, DOCUMENT, null, PERSON, "Is this safe?");
        assertThat(dispatcher.perform(action("resolve", KEY, new ActionInput.Resolve(THREAD)), client, op -> {}))
                .isEqualTo(ActionHandler.Failure.REFUSED);
        wiki.row(QUESTION).put("resolvedAt", "2027-01-01T00:00:00Z");
        assertThat(dispatcher.perform(action("reopen", LATER_KEY, new ActionInput.Reopen(THREAD)), client, op -> {}))
                .isEqualTo(ActionHandler.Failure.REFUSED);
        assertThat(wiki.writes).isEmpty();
    }

    @Test
    void shouldNotMistakeAFailedReadForDeletionOrResendAnUnconfirmedWrite() {
        wiki.readAnswer = HttpStatus.FORBIDDEN;
        assertThatThrownBy(() -> dispatcher.find(reply(), client)).isInstanceOf(OutlineApiException.class);
        wiki.readAnswer = HttpStatus.OK;
        wiki.writeAnswer = HttpStatus.FORBIDDEN;
        assertThat(dispatcher.perform(reply(), client, op -> {})).isEqualTo(ActionHandler.Failure.REFUSED);
        wiki.writeAnswer = HttpStatus.BAD_GATEWAY;
        assertThatThrownBy(() -> dispatcher.perform(reply(), client, op -> {})).isInstanceOf(OutlineApiException.class);
        assertThat(wiki.writes).containsExactly("comments.create", "comments.create");
    }
    /** Keeps comments as Outline does, and answers as its API does. */
    private static final class ScriptedOutline {
        private static final JsonMapper JSON = JsonMapper.shared();

        final Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
        final List<String> writes = new ArrayList<>();
        JsonNode last = JSON.createObjectNode();
        List<Map<String, Object>> users = List.of(Map.of("id", PERSON, "role", "guest", "isSuspended", false));
        HttpStatus documentAnswer = HttpStatus.OK;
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
            row.put("createdAt", "2026-12-01T00:00:00Z");
            row.put("updatedAt", "2026-12-01T00:00:00Z");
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
            if (method.equals("auth.info"))
                return json(
                        HttpStatus.OK,
                        Map.of(
                                "data",
                                Map.of("team", Map.of("id", "team"), "user", Map.of("id", BOT, "isSuspended", false))));
            if (method.equals("documents.info")) {
                if (documentAnswer.isError())
                    return json(
                            documentAnswer,
                            Map.of(
                                    "error",
                                    documentAnswer == HttpStatus.NOT_FOUND ? "not_found" : "authorization_error"));
                return json(
                        HttpStatus.OK,
                        Map.of(
                                "data",
                                Map.of(
                                        "id",
                                        DOCUMENT,
                                        "text",
                                        "One passage. Same. Same.",
                                        "collectionId",
                                        "collection",
                                        "revision",
                                        3,
                                        "publishedAt",
                                        "2026-11-30T00:00:00Z")));
            }
            if (method.equals("documents.users")) return page(users);
            if (method.equals("comments.list")) return page(List.copyOf(rows.values()));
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
                case "comments.resolve" -> row(id).put("resolvedAt", "2027-01-01T00:00:00Z");
                case "comments.unresolve" -> row(id).remove("resolvedAt");
                case "comments.create" -> {
                    put(
                            id,
                            body.path("documentId").asString(),
                            body.has("parentCommentId")
                                    ? body.path("parentCommentId").asString()
                                    : null,
                            BOT,
                            JSON.convertValue(body.path("data"), Map.class));
                    if (body.has("anchorText"))
                        row(id).put("anchorText", body.path("anchorText").asString());
                }
                case "comments.update" -> row(id).put("data", JSON.convertValue(body.path("data"), Map.class));
                case "comments.delete" -> rows.remove(id);
                case "comments.add_reaction" ->
                    row(id).put(
                                    "reactions",
                                    List.of(Map.of(
                                            "emoji", body.path("emoji").asString(), "userIds", List.of(PERSON, BOT))));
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

        private static Mono<ClientResponse> page(List<?> data) {
            return json(
                    HttpStatus.OK,
                    Map.of("pagination", Map.of("offset", 0, "limit", 100, "total", data.size()), "data", data));
        }

        private static Mono<ClientResponse> json(HttpStatus status, Object body) {
            var response = ClientResponse.create(status);
            if (status == HttpStatus.TOO_MANY_REQUESTS) response.header("Retry-After", "600");
            return Mono.just(response.header(HttpHeaders.CONTENT_TYPE, "application/json")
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
