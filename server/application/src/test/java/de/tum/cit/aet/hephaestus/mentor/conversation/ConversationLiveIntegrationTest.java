package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.mentor.conversation.web.ConversationLiveHub;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.yaml.snakeyaml.Yaml;
import reactor.core.Disposable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The live stream of a developer's conversation: a snapshot on every connect, then the committed changes of their
 * own conversation and no one else's, carried between processes by PostgreSQL notifications.
 */
class ConversationLiveIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ConversationTurnClaims claims;

    private static final String MEMBER = "mock-jwt-token-for-mentor-user";
    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final String SNAPSHOT = "snapshot";
    private static final String ENTRY = "entry";
    private static final String TURN = "turn";
    private static final String READ = "read";

    @Autowired
    private WebTestClient client;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnRepository turnRepository;

    @Autowired
    private ConversationLedgerNotifications notifications;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ConversationLiveHub hub;

    @Autowired
    private SqlStatementCounter statements;

    private User developer;
    private User colleague;
    private Workspace workspace;

    @BeforeEach
    void setUpWorkspace() {
        developer = persistUser("mentor");
        colleague = persistUser("ask-live-colleague");
        workspace =
                createWorkspace("ask-live", "Hephaestus live", "ask-live", AccountType.ORG, persistUser("live-owner"));
        ensureMembership(workspace, developer, WorkspaceRole.MEMBER);
        ensureMembership(workspace, colleague, WorkspaceRole.MEMBER);
    }

    /** One open stream; the test cancels it. */
    private record Stream(List<ServerSentEvent<String>> events, AtomicBoolean ended, Disposable subscription) {

        boolean has(String name, String content) {
            return events.stream()
                    .anyMatch(event -> name.equals(event.event())
                            && event.data() != null
                            && event.data().contains(content));
        }
    }

    private Stream open() {
        return open(MEMBER, null);
    }

    private Stream open(@Nullable String lastEventId) {
        return open(MEMBER, lastEventId);
    }

    /** A stream opened with a bearer token, as a native client opens it, optionally naming the last event it saw. */
    private Stream open(String token, @Nullable String lastEventId) {
        List<ServerSentEvent<String>> events = new CopyOnWriteArrayList<>();
        AtomicBoolean ended = new AtomicBoolean();
        Disposable subscription = client.get()
                .uri("/workspaces/ask-live/conversation/events")
                .headers(headers -> {
                    headers.setBearerAuth(token);
                    if (lastEventId != null) {
                        headers.set("Last-Event-ID", lastEventId);
                    }
                })
                .accept(MediaType.TEXT_EVENT_STREAM)
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM)
                .expectHeader()
                .valueEquals("X-Content-Type-Options", "nosniff")
                .returnResult(new ParameterizedTypeReference<ServerSentEvent<String>>() {})
                .getResponseBody()
                .filter(event -> event.event() != null || event.comment() != null)
                .subscribe(events::add, failure -> ended.set(true), () -> ended.set(true));
        return new Stream(events, ended, subscription);
    }

    private ExecutorService readerExecutor() {
        return (ExecutorService) Objects.requireNonNull(ReflectionTestUtils.getField(hub, "reader"));
    }

    /** The hub's one reader thread, which reads every snapshot and change for the streams. */
    private Thread reader() {
        try {
            return readerExecutor().submit(Thread::currentThread).get(WAIT.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("The hub's reader thread did not answer", e);
        }
    }

    private void awaitListening() {
        ConversationLedgerProbe.on(notifications).awaitListening(transactions, turnRepository, WAIT);
    }

    private ConversationTurnService.Submission submit(User author, String text) {
        Conversation main = conversations.findOrCreateMain(workspace.getId(), accountId(author));
        return turns.submit(
                workspace.getId(),
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP, text, UUID.randomUUID().toString(), null, null));
    }

    @Test
    void shouldSendASnapshotAndThenTheDevelopersOwnChangesWhenTheLedgerChanges() {
        Stream stream = open();
        try {
            await().atMost(WAIT).until(() -> stream.has(SNAPSHOT, "\"activeTurns\":[]"));
            awaitListening();

            ConversationTurnService.Submission foreign = submit(colleague, "A colleague's question");
            ConversationTurnService.Submission own = submit(developer, "My question");
            turns.stop(workspace.getId(), own.turn().getId());

            await().atMost(WAIT)
                    .until(() -> stream.has(ENTRY, own.question().getId().toString())
                            && stream.has(TURN, "\"status\":\"STOPPED\""));
            assertThat(stream.has(ENTRY, "\"text\":\"My question\"")).isTrue();
            assertThat(stream.has(TURN, own.turn().getId().toString())).isTrue();
            assertThat(stream.events())
                    .noneMatch(event -> event.data() != null
                            && (event.data().contains(foreign.turn().getId().toString())
                                    || event.data()
                                            .contains(foreign.question().getId().toString())));
        } finally {
            stream.subscription().dispose();
        }
    }

    @Test
    void shouldSendTheSnapshotFirstThenTurnsEntriesAndPingsInTheShapeTheApiDocuments() {
        // The single reader cannot queue the snapshot until the client has received the response headers.
        var release = new CompletableFuture<Void>();
        readerExecutor().execute(release::join);
        Stream stream;
        try {
            stream = open();
        } finally {
            release.complete(null);
        }
        try {
            await().atMost(WAIT).until(() -> !stream.events().isEmpty());
            awaitListening();
            ConversationTurnService.Submission own = submit(developer, "Is the contract kept?");
            await().atMost(WAIT)
                    .until(() -> stream.has(TURN, own.turn().getId().toString())
                            && stream.has(ENTRY, own.question().getId().toString()));
            ReflectionTestUtils.invokeMethod(hub, "heartbeat");
            await().atMost(WAIT)
                    .until(() -> stream.events().stream().anyMatch(event -> "ping".equals(event.comment())));

            assertThat(stream.events().getFirst().event()).isEqualTo(SNAPSHOT);
            Map<String, String> schemas = Map.of(
                    SNAPSHOT,
                    "Conversation",
                    TURN,
                    "ConversationTurn",
                    ENTRY,
                    "ConversationEntry",
                    READ,
                    "ConversationRead");
            for (ServerSentEvent<String> event : stream.events()) {
                if (event.event() == null) {
                    continue;
                }
                assertThat(schemas).containsKey(event.event());
                assertMatchesSchema(event.data(), Objects.requireNonNull(schemas.get(event.event())));
            }
        } finally {
            stream.subscription().dispose();
        }
    }

    /** The last turn event of the stream for this turn, as the client reads it. */
    private static Optional<JsonNode> lastTurn(Stream stream, ConversationTurnService.Submission submitted) {
        String id = submitted.turn().getId().toString();
        return stream.events().stream()
                .filter(event -> TURN.equals(event.event())
                        && event.data() != null
                        && event.data().contains(id))
                .reduce((earlier, later) -> later)
                .map(event -> JsonMapper.shared().readTree(Objects.requireNonNull(event.data())));
    }

    @Test
    void shouldSayInTheStreamThatAQuestionWaitsForAFreeHephaestusAndGiveNoReasonForOneThatDoesNot() {
        Stream stream = open();
        try {
            await().atMost(WAIT).until(() -> stream.has(SNAPSHOT, "\"activeTurns\":[]"));
            awaitListening();
            // The suite's deployment has one Hephaestus slot (application-test.yml), and a started turn takes it.
            submit(colleague, "A colleague's question");
            assertThat(claims.claimNext()).isPresent();

            ConversationTurnService.Submission waiting = submit(developer, "Is Hephaestus free?");
            ConversationTurnService.Submission followUp = submit(developer, "And after that?");

            await().atMost(WAIT)
                    .until(() -> lastTurn(stream, waiting).isPresent()
                            && lastTurn(stream, followUp).isPresent());
            assertThat(lastTurn(stream, waiting)
                            .orElseThrow()
                            .path("waitingFor")
                            .asString())
                    .isEqualTo("CAPACITY");
            assertThat(lastTurn(stream, followUp).orElseThrow().has("waitingFor"))
                    .as("it waits for the question before it, and zod refuses a null")
                    .isFalse();
        } finally {
            stream.subscription().dispose();
        }
    }

    /** The OpenAPI schemas the generated clients are built from. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> schema(String name) throws Exception {
        Map<String, Object> spec =
                new Yaml().load(Files.readString(Path.of("..", "openapi.yaml"), StandardCharsets.UTF_8));
        Map<String, Object> components = (Map<String, Object>) Objects.requireNonNull(spec.get("components"));
        Map<String, Object> schemas = (Map<String, Object>) Objects.requireNonNull(components.get("schemas"));
        return (Map<String, Object>) Objects.requireNonNull(schemas.get(name), name);
    }

    /** Every property is one the schema declares, and every property it requires is there. */
    @SuppressWarnings("unchecked")
    private void assertMatchesSchema(@Nullable String data, String name) {
        assertThat(data).as(name).isNotNull();
        try {
            Map<String, Object> schema = schema(name);
            Set<String> declared = ((Map<String, Object>) Objects.requireNonNull(schema.get("properties"))).keySet();
            List<String> required = (List<String>) schema.getOrDefault("required", List.of());
            Set<String> sent = new HashSet<>(JsonMapper.shared().readTree(data).propertyNames());
            assertThat(declared).as("%s declares every property sent", name).containsAll(sent);
            assertThat(sent).as("%s sends every required property", name).containsAll(required);
        } catch (Exception e) {
            throw new AssertionError("Could not check " + name + " against openapi.yaml", e);
        }
    }

    @Test
    void shouldCloseTheStreamWithoutFurtherContentWhenTheDeveloperLeavesTheWorkspace() {
        Stream stream = open();
        try {
            await().atMost(WAIT).until(() -> stream.has(SNAPSHOT, "\"activeTurns\":[]"));
            awaitListening();
            ConversationTurnService.Submission own = submit(developer, "Before I leave");
            await().atMost(WAIT)
                    .until(() -> stream.has(ENTRY, own.question().getId().toString()));

            jdbc.update(
                    "DELETE FROM membership WHERE workspace_id = ? AND account_id = ?",
                    workspace.getId(),
                    accountId(developer));
            turns.stop(workspace.getId(), own.turn().getId());

            await().atMost(WAIT).untilTrue(stream.ended());
            assertThat(stream.has(TURN, "\"status\":\"STOPPED\"")).isFalse();
        } finally {
            stream.subscription().dispose();
        }
    }

    @Test
    void shouldSendTheCurrentStateAgainWhenTheClientReconnects() {
        ConversationTurnService.Submission own = submit(developer, "Still waiting?");
        Stream first = open();
        try {
            await().atMost(WAIT)
                    .until(() -> first.has(SNAPSHOT, own.turn().getId().toString()));
        } finally {
            first.subscription().dispose();
        }

        // There is no resume by event id: a reconnect, whatever it names, starts from a fresh snapshot.
        Stream second = open("snapshot-1");
        try {
            await().atMost(WAIT)
                    .until(() -> second.has(SNAPSHOT, own.turn().getId().toString()));
            assertThat(second.events().getFirst().event()).isEqualTo(SNAPSHOT);
            assertThat(second.events().getFirst().data())
                    .contains("\"id\":\"" + own.turn().getConversationId() + "\"");
        } finally {
            second.subscription().dispose();
        }
    }

    /**
     * Two developers reconnect at the same time. Each stream starts with its own developer's snapshot and then carries
     * only that developer's changes, never the other's.
     */
    @Test
    void shouldKeepEachDevelopersSnapshotAndChangesSeparateWhenBothReconnect() {
        User peer = persistUser("testuser");
        ensureMembership(workspace, peer, WorkspaceRole.MEMBER);
        String peerToken = "mock-jwt-token-for-test-user";
        Stream first = open();
        Stream firstPeer = open(peerToken, null);
        try {
            await().atMost(WAIT)
                    .until(() ->
                            first.has(SNAPSHOT, "\"activeTurns\":[]") && firstPeer.has(SNAPSHOT, "\"activeTurns\":[]"));
        } finally {
            first.subscription().dispose();
            firstPeer.subscription().dispose();
        }

        var foreign = submit(peer, "A colleague's question");
        claims.claim(foreign.turn());
        var own = submit(developer, "My question");

        Stream developerStream = open();
        Stream peerStream = open(peerToken, null);
        try {
            await().atMost(WAIT)
                    .until(() -> developerStream.has(
                                    SNAPSHOT, own.turn().getId().toString())
                            && peerStream.has(SNAPSHOT, foreign.turn().getId().toString()));
            assertThat(developerStream.events().getFirst().event()).isEqualTo(SNAPSHOT);
            assertThat(developerStream.events().getFirst().data())
                    .contains(own.turn().getConversationId().toString());
            assertThat(peerStream.events().getFirst().event()).isEqualTo(SNAPSHOT);
            assertThat(peerStream.events().getFirst().data())
                    .contains(foreign.turn().getConversationId().toString(), "\"status\":\"RUNNING\"");
            awaitListening();

            var foreignFollowUp = submit(peer, "A colleague's follow-up question");
            var ownFollowUp = submit(developer, "My follow-up question");
            await().atMost(WAIT)
                    .until(() -> peerStream.has(
                                    ENTRY, foreignFollowUp.question().getId().toString())
                            && peerStream.has(
                                    TURN, foreignFollowUp.turn().getId().toString())
                            && developerStream.has(
                                    ENTRY, ownFollowUp.question().getId().toString())
                            && developerStream.has(
                                    TURN, ownFollowUp.turn().getId().toString()));

            assertThat(developerStream.events())
                    .extracting(ServerSentEvent::data)
                    .filteredOn(Objects::nonNull)
                    .allSatisfy(data -> assertThat(data)
                            .doesNotContain(
                                    foreign.turn().getConversationId().toString(),
                                    foreign.turn().getId().toString(),
                                    foreign.question().getId().toString(),
                                    foreignFollowUp.turn().getId().toString(),
                                    foreignFollowUp.question().getId().toString()));
            assertThat(peerStream.events())
                    .extracting(ServerSentEvent::data)
                    .filteredOn(Objects::nonNull)
                    .allSatisfy(data -> assertThat(data)
                            .doesNotContain(
                                    own.turn().getConversationId().toString(),
                                    own.turn().getId().toString(),
                                    own.question().getId().toString(),
                                    ownFollowUp.turn().getId().toString(),
                                    ownFollowUp.question().getId().toString()));
        } finally {
            developerStream.subscription().dispose();
            peerStream.subscription().dispose();
        }
    }

    /**
     * The snapshot on open, after a resync and on a reconnect reads the developer's rows with their account bound as
     * the owner of its transaction, as the conversation tables' owner policy needs.
     */
    @Test
    void shouldReadEverySnapshotWithTheDevelopersAccountBoundWhenTheStreamOpensResyncsOrReconnects() {
        ConversationTurnService.Submission own = submit(developer, "Whose rows are these?");
        String turnId = own.turn().getId().toString();

        var measured = statements.measureOwnersOn(reader(), () -> {
            Stream first = open();
            try {
                await().atMost(WAIT).until(() -> first.has(SNAPSHOT, turnId));
                hub.resync();
                await().atMost(WAIT)
                        .until(() -> first.events().stream()
                                        .filter(event -> SNAPSHOT.equals(event.event())
                                                && event.data() != null
                                                && event.data().contains(turnId))
                                        .count()
                                >= 2);
            } finally {
                first.subscription().dispose();
            }
            Stream second = open("snapshot-1");
            try {
                await().atMost(WAIT).until(() -> second.has(SNAPSHOT, turnId));
            } finally {
                second.subscription().dispose();
            }
            return own;
        });

        var reads = ConversationStatements.of(measured);
        assertThat(reads)
                .as("the snapshots' reads of the conversation tables")
                .isNotEmpty()
                .extracting(SqlStatementCounter.Sent::owner)
                .doesNotContainNull()
                .contains(accountId(developer));
        assertThat(reads)
                .allSatisfy(statement -> assertThat(statement.readOnly())
                        .as("a snapshot reads in a read-only transaction: %s", statement.sql())
                        .isTrue());
    }

    /**
     * A change is read with its developer's account bound as the owner, and only for a developer with a stream open on
     * this server: a colleague's change, with no stream of theirs here, is not read at all.
     */
    @Test
    void shouldReadOnlyTheStreamingDevelopersChangesWithTheirAccountBoundWhenTheLedgerChanges() {
        Stream stream = open();
        try {
            await().atMost(WAIT).until(() -> stream.has(SNAPSHOT, "\"activeTurns\":[]"));
            awaitListening();

            var measured = statements.measureOwnersOn(reader(), () -> {
                submit(colleague, "A colleague's question");
                ConversationTurnService.Submission own = submit(developer, "My question");
                // The ledger delivers in commit order and the reader reads in that order: the colleague's change
                // was handled before the developer's arrives.
                await().atMost(WAIT)
                        .until(() -> stream.has(ENTRY, own.question().getId().toString())
                                && stream.has(TURN, own.turn().getId().toString()));
                return own;
            });

            var reads = ConversationStatements.of(measured);
            assertThat(reads)
                    .as("the live reads of the conversation tables")
                    .isNotEmpty()
                    .extracting(SqlStatementCounter.Sent::owner)
                    .doesNotContainNull()
                    .contains(accountId(developer))
                    .doesNotContain(accountId(colleague));
            assertThat(reads)
                    .allSatisfy(statement -> assertThat(statement.readOnly())
                            .as("a change is read in a read-only transaction: %s", statement.sql())
                            .isTrue());
        } finally {
            stream.subscription().dispose();
        }
    }

    @Test
    void shouldGiveAStreamOpenedOnAnotherDeviceTheReadMarker() {
        submit(developer, "Read on my phone");
        markRead(MEMBER, "2026-10-12T14:41:00Z");

        Stream other = open();
        try {
            await().atMost(WAIT).until(() -> other.has(SNAPSHOT, "\"lastReadAt\":\"2026-10-12T14:41:00Z\""));
        } finally {
            other.subscription().dispose();
        }
    }

    @Test
    void shouldTellTheDevelopersOtherOpenStreamWhenTheyReadOnOneDeviceAndTellNoColleague() {
        submit(developer, "Read me on two devices");
        User reader = persistUser("testuser");
        ensureMembership(workspace, reader, WorkspaceRole.MEMBER);
        submit(reader, "A colleague's own question");
        Stream laptop = open();
        Stream phone = open();
        Stream colleague = open("mock-jwt-token-for-test-user", null);
        try {
            await().atMost(WAIT)
                    .until(() -> !laptop.events().isEmpty()
                            && !phone.events().isEmpty()
                            && !colleague.events().isEmpty());
            awaitListening();

            markRead(MEMBER, "2026-10-12T14:41:00Z");

            await().atMost(WAIT).until(() -> phone.has(READ, "\"lastReadAt\":\"2026-10-12T14:41:00Z\""));
            await().atMost(WAIT).until(() -> laptop.has(READ, "2026-10-12T14:41:00Z"));
            assertMatchesSchema(
                    phone.events().stream()
                            .filter(event -> READ.equals(event.event()))
                            .findFirst()
                            .orElseThrow()
                            .data(),
                    "ConversationRead");

            // An earlier time from another device moves nothing and sends nothing.
            markRead(MEMBER, "2026-10-12T10:00:00Z");
            // A later change of the developer's own ledger proves the streams caught up with the earlier read.
            ConversationTurnService.Submission own = submit(developer, "After the read");
            await().atMost(WAIT)
                    .until(() -> phone.has(ENTRY, own.question().getId().toString()));
            assertThat(phone.events().stream().filter(event -> READ.equals(event.event())))
                    .hasSize(1);
            assertThat(colleague.events()).noneMatch(event -> READ.equals(event.event()));
        } finally {
            laptop.subscription().dispose();
            phone.subscription().dispose();
            colleague.subscription().dispose();
        }
    }

    private void markRead(String token, String at) {
        client.put()
                .uri("/workspaces/ask-live/conversation/read")
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("at", at))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    void shouldRefuseAnotherStreamWhenTheDeveloperHoldsTenOpen() {
        List<Stream> streams = new ArrayList<>();
        try {
            for (int opened = 0; opened < ConversationLiveHub.MAX_STREAMS_PER_DEVELOPER; opened++) {
                streams.add(open());
            }

            client.get()
                    .uri("/workspaces/ask-live/conversation/events")
                    .headers(headers -> headers.setBearerAuth(MEMBER))
                    .accept(MediaType.TEXT_EVENT_STREAM)
                    .exchange()
                    .expectStatus()
                    .isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                    .expectBody(Void.class);
        } finally {
            streams.forEach(stream -> stream.subscription().dispose());
        }
    }
}
