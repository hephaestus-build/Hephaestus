package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationRefusal;
import de.tum.cit.aet.hephaestus.mentor.conversation.web.ConversationReplicaStreams;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** The app's Hephaestus routes, through the real filter chain, as the developer the token signs in. */
class ConversationControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ConversationTurnClaims claims;

    /** Signs in as the user with login {@code conversation}. */
    private static final String MEMBER = "mock-jwt-token-for-mentor-user";

    @LocalServerPort
    private int port;

    @Autowired
    private WebTestClient client;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private WorkspaceModelAssignmentRepository bindings;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationEntryService entryService;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private ConversationEntryRepository entryRepository;

    @Autowired
    private ConversationTurnRepository turnRepository;

    @Autowired
    private ConversationTimeline timeline;

    @Autowired
    private ConversationSituation situation;

    @Autowired
    private ConversationRedaction redaction;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private ConversationScopeFence scopeFence;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private AccountDirectory accounts;

    private User developer;
    private Workspace workspace;
    private WorkspaceModelAssignment binding;

    @BeforeEach
    void setUpWorkspace() {
        developer = persistUser("mentor");
        workspace = createWorkspace("ask-api", "Hephaestus API", "ask-api", AccountType.ORG, persistUser("ask-owner"));
        ensureMembership(workspace, developer, WorkspaceRole.MEMBER);
        var connection = connections.save(LlmCatalogTestFixtures.connection("ask-api"));
        var model = models.save(LlmCatalogTestFixtures.cloudModel(connection, "ask-api", "ask-model"));
        binding = bindings.save(LlmCatalogTestFixtures.conversationBinding(workspace, model));
        // Hephaestus answers nobody who has not chosen an AI.
        accounts.setAiChoice(accountId(developer), AiChoice.CLOUD, "2026-12-23");
    }

    private WebTestClient.ResponseSpec ask(UUID requestId, String text, @Nullable UUID parentEntryId) {
        return ask(requestId, text, parentEntryId, List.of());
    }

    private WebTestClient.ResponseSpec ask(
            UUID requestId, String text, @Nullable UUID parentEntryId, List<ConversationAnchors.Anchor> anchors) {
        Map<String, Object> body = new HashMap<>();
        body.put("requestId", requestId);
        body.put("text", text);
        body.put("parentEntryId", parentEntryId);
        body.put("pageContext", "Pull request #421 in acme/web");
        if (!anchors.isEmpty()) {
            body.put(
                    "anchors",
                    anchors.stream()
                            .map(anchor -> {
                                Map<String, Object> wire = new HashMap<>();
                                wire.put("kind", anchor.kind().name());
                                wire.put("id", anchor.id());
                                wire.put("revision", anchor.revision());
                                wire.put("teamId", anchor.teamId());
                                return wire;
                            })
                            .toList());
        }
        return client.post()
                .uri("/workspaces/ask-api/conversation/turns")
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    /** Sends the body as written, so a JSON escape reaches the server as the escape and Jackson decodes it. */
    private WebTestClient.ResponseSpec askWithBody(String json) {
        return client.post()
                .uri("/workspaces/ask-api/conversation/turns")
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(json)
                .exchange();
    }

    private WebTestClient.BodyContentSpec get(String path) {
        return client.get()
                .uri("/workspaces/ask-api/conversation" + path)
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody();
    }

    private WebTestClient.ResponseSpec write(String method, String path, @Nullable Object body) {
        WebTestClient.RequestBodySpec request = client.method(HttpMethod.valueOf(method))
                .uri("/workspaces/ask-api/conversation" + path)
                .headers(headers -> headers.setBearerAuth(MEMBER));
        return body == null
                ? request.exchange()
                : request.contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(body)
                        .exchange();
    }

    private Conversation main() {
        return conversations.findOrCreateMain(workspace.getId(), accountId(developer));
    }

    private ConversationTurnService.Submission submit(Conversation conversation, String text) {
        return turns.submit(
                workspace.getId(),
                conversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP, text, UUID.randomUUID().toString(), null, null));
    }

    @Test
    void shouldAnswerWithAnEmptyConversationWhenTheDeveloperNeverWrote() {
        get("").jsonPath("$.id")
                .doesNotExist()
                .jsonPath("$.latestSeq")
                .isEqualTo(0)
                .jsonPath("$.activeTurns.length()")
                .isEqualTo(0);
        get("/entries").jsonPath("$.content.length()").isEqualTo(0);
    }

    @Test
    void shouldMoveTheAnswerWatermarkOnlyForAShownHephaestusAnswerInTheConversationOrAThread() throws Exception {
        Conversation main = main();
        ConversationEntry first =
                entryService.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("One"));
        assertThat(lastAnswerAt()).isEqualTo(stored(first));

        Thread.sleep(5); // NOPMD - the next answer needs a later timestamp, which needs real elapsed time
        Conversation thread = conversations.openThread(workspace.getId(), first.getId());
        ConversationEntry inThread = entryService.append(
                workspace.getId(), thread.getId(), ConversationLedgerFixtures.hephaestus("In a thread"));
        assertThat(lastAnswerAt()).as("an answer in a thread").isEqualTo(stored(inThread));

        Thread.sleep(5); // NOPMD - the next answer needs a later timestamp, which needs real elapsed time
        submit(main, "A question is not an answer.");
        assertThat(lastAnswerAt()).as("a question").isEqualTo(stored(inThread));

        entryService.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.serverMessage("weekly"));
        assertThat(lastAnswerAt()).as("an earlier system message").isEqualTo(stored(inThread));

        redaction.redact(List.of(inThread.getId()));
        assertThat(lastAnswerAt()).as("an erased answer is not shown").isEqualTo(stored(first));
    }

    @Test
    void shouldKeepTheThreadOfAnErasedSystemMessageWithoutItsWords() throws Exception {
        var parent = entryService.append(
                workspace.getId(), main().getId(), ConversationLedgerFixtures.serverMessage("weekly"));
        var thread = conversations.openThread(workspace.getId(), parent.getId());
        submit(thread, "What should I try?");
        redaction.redact(List.of(parent.getId()));

        get("/entries")
                .jsonPath("$.content[0].id")
                .isEqualTo(parent.getId().toString())
                .jsonPath("$.content[0].deleted")
                .isEqualTo(true)
                .jsonPath("$.content[0].text")
                .isEqualTo("")
                .jsonPath("$.content[0].thread.replyCount")
                .isEqualTo(1);
    }

    private @Nullable Instant lastAnswerAt() {
        byte[] body = get("").returnResult().getResponseBody();
        JsonNode value = JsonMapper.shared().readTree(body).path("lastAnswerAt");
        return value.isString() ? Instant.parse(value.asString()) : null;
    }

    /** The entry's time as PostgreSQL keeps it, rounded to microseconds. */
    private Instant stored(ConversationEntry entry) {
        return entryRepository.findById(entry.getId()).orElseThrow().getCreatedAt();
    }

    @Test
    void shouldKeepTheLatestReadTimeForEveryDeviceAndLetNoOtherMemberMoveIt() {
        Conversation main = main();
        entryService.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Answer"));
        Instant read = Instant.parse("2026-10-12T14:41:00Z");

        write("PUT", "/read", Map.of("at", read.toString()))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.lastReadAt")
                .isEqualTo(read.toString());
        assertThat(lastReadAt()).isEqualTo(read);

        write("PUT", "/read", Map.of("at", read.minusSeconds(3600).toString()))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.lastReadAt")
                .isEqualTo(read.toString());
        assertThat(lastReadAt()).as("an earlier time from another device").isEqualTo(read);

        // Another member marks only their own conversation; the request names none.
        ensureMembership(workspace, persistUser("testuser"), WorkspaceRole.MEMBER);
        client.put()
                .uri("/workspaces/ask-api/conversation/read")
                .headers(headers -> headers.setBearerAuth("mock-jwt-token-for-test-user"))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("at", read.plusSeconds(3600).toString()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.lastReadAt")
                .doesNotExist();
        assertThat(lastReadAt()).isEqualTo(read);

        write("PUT", "/read", Map.of("at", "2999-01-01T00:00:00Z"))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertThat(lastReadAt()).as("never past now").isBefore(Instant.now().plusSeconds(60));
    }

    private @Nullable Instant lastReadAt() {
        byte[] body = get("").returnResult().getResponseBody();
        JsonNode value = JsonMapper.shared().readTree(body).path("lastReadAt");
        return value.isString() ? Instant.parse(value.asString()) : null;
    }

    @Test
    void shouldStoreTheQuestionOnceWithItsPageContextWhenTheSameRequestIsSentTwice() {
        UUID requestId = UUID.randomUUID();

        ask(requestId, "How did my last review go?", null)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.turn.status")
                .isEqualTo("QUEUED")
                .jsonPath("$.turn.attempt")
                .isEqualTo(0)
                .jsonPath("$.turn.requestId")
                .isEqualTo(requestId.toString())
                .jsonPath("$.question.kind")
                .isEqualTo("USER")
                .jsonPath("$.question.surface")
                .isEqualTo("APP")
                .jsonPath("$.question.text")
                .isEqualTo("How did my last review go?")
                .jsonPath("$.question.requestId")
                .isEqualTo(requestId.toString());
        ask(requestId, "How did my last review go?", null).expectStatus().isOk().expectBody(Void.class);

        ConversationTurn turn = turnRepository
                .findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString())
                .orElseThrow();
        assertThat(turn.getPageContext()).isEqualTo("Pull request #421 in acme/web");
        assertThat(situation.render(workspace.getId(), turn.getId(), ZoneOffset.UTC))
                .contains("They asked from this page in Hephaestus: Pull request #421 in acme/web.");
        assertThat(turnRepository.findByWorkspaceIdAndConversationIdAndStatus(
                        workspace.getId(), turn.getConversationId(), ConversationTurn.Status.QUEUED))
                .extracting(ConversationTurn::getId)
                .containsExactly(turn.getId());
        get("/entries")
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].turnId")
                .isEqualTo(turn.getId().toString());
    }

    @Test
    void shouldRefuseAQuestionWithAHalfEmojiAndStoreNothing() {
        UUID requestId = UUID.randomUUID();

        askWithBody("{\"requestId\":\"" + requestId + "\",\"text\":\"Was this fine \\ud83d?\"}")
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errors.text[0]")
                .isEqualTo("A character in your text cannot be stored. Remove it and try again.");

        assertThat(turnRepository.findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString()))
                .isEmpty();
        assertThat(entryRepository.existsByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString()))
                .isFalse();
    }

    @Test
    void shouldRefuseAQuestionWithANullCharacterAndStoreNothing() {
        UUID requestId = UUID.randomUUID();

        askWithBody("{\"requestId\":\"" + requestId + "\",\"text\":\"Was this fine \\u0000?\"}")
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errors.text[0]")
                .isEqualTo("A character in your text cannot be stored. Remove it and try again.");

        assertThat(turnRepository.findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString()))
                .isEmpty();
        assertThat(entryRepository.existsByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString()))
                .isFalse();
    }

    @Test
    void shouldRefuseAQuestionWithAHalfEmojiInItsPageContextAndStoreNothing() {
        UUID requestId = UUID.randomUUID();

        askWithBody("{\"requestId\":\"" + requestId
                        + "\",\"text\":\"Was this fine?\",\"pageContext\":\"Pull request \\ude00\"}")
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errors.pageContext[0]")
                .isEqualTo("A character in your text cannot be stored. Remove it and try again.");

        assertThat(turnRepository.findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString()))
                .isEmpty();
        assertThat(entryRepository.existsByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString()))
                .isFalse();
    }

    @Test
    void shouldAnswerARetryOfAQuestionWithAnEmojiWithTheSameTurn() {
        UUID requestId = UUID.randomUUID();
        // A pair of two UTF-16 units is one character, so the text is stored as sent.
        String text = "Was this fine \uD83D\uDE00?";

        JsonNode first = Objects.requireNonNull(ask(requestId, text, null)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
        JsonNode second = Objects.requireNonNull(ask(requestId, text, null)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());

        ConversationTurn turn = turnRepository
                .findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString())
                .orElseThrow();
        assertThat(first.path("turn").path("id").asString())
                .isEqualTo(turn.getId().toString());
        assertThat(second.path("turn").path("id").asString())
                .isEqualTo(turn.getId().toString());
        assertThat(second.path("question").path("text").asString()).isEqualTo(text);
        get("/entries")
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].turnId")
                .isEqualTo(turn.getId().toString());
    }

    @Test
    void shouldStillAcceptAQuestionOfInvisibleCharactersOnly() {
        // The malformed-text rule must not change whether invisible words count as a question.
        ask(UUID.randomUUID(), "\u200b", null).expectStatus().isOk().expectBody(Void.class);
    }

    /** An admin switches Hephaestus off for the workspace, so admission refuses every new question. */
    private void switchHephaestusOff() {
        binding.setEnabled(false);
        bindings.save(binding);
    }

    private void expectRefusedAsUnavailable(WebTestClient.ResponseSpec response) {
        response.expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.CONVERSATION_REFUSED.uri().toString())
                .jsonPath("$.label.code")
                .isEqualTo("conversation.refused.unavailable");
    }

    @Test
    void shouldReturnTheStoredQuestionWhenARetryReusesItsRequestIdAndAdmissionRefusesNow() {
        UUID requestId = UUID.randomUUID();
        ask(requestId, "Did the review hold up?", null).expectStatus().isOk().expectBody(Void.class);
        ConversationTurn stored = turnRepository
                .findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString())
                .orElseThrow();
        switchHephaestusOff();

        ask(requestId, "Did the review hold up?", null)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.turn.id")
                .isEqualTo(stored.getId().toString())
                .jsonPath("$.question.requestId")
                .isEqualTo(requestId.toString())
                .jsonPath("$.question.text")
                .isEqualTo("Did the review hold up?");

        assertThat(turnRepository.findByWorkspaceIdAndConversationIdAndStatus(
                        workspace.getId(), stored.getConversationId(), ConversationTurn.Status.QUEUED))
                .extracting(ConversationTurn::getId)
                .containsExactly(stored.getId());
    }

    @Test
    void shouldReturnTheStoredReplyWhenARetryOfAThreadReplyReusesItsRequestIdAndAdmissionRefusesNow() {
        ConversationEntry answer = entryService.append(
                workspace.getId(), main().getId(), ConversationLedgerFixtures.hephaestus("Your review held up."));
        UUID requestId = UUID.randomUUID();
        ask(requestId, "Why did it hold up?", answer.getId())
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        ConversationTurn stored = turnRepository
                .findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString())
                .orElseThrow();
        switchHephaestusOff();

        ask(requestId, "Why did it hold up?", answer.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.turn.id")
                .isEqualTo(stored.getId().toString())
                .jsonPath("$.turn.parentEntryId")
                .isEqualTo(answer.getId().toString())
                .jsonPath("$.question.text")
                .isEqualTo("Why did it hold up?");

        assertThat(turnRepository.findByWorkspaceIdAndConversationIdAndStatus(
                        workspace.getId(), stored.getConversationId(), ConversationTurn.Status.QUEUED))
                .extracting(ConversationTurn::getId)
                .containsExactly(stored.getId());
    }

    @Test
    void shouldRefuseAQuestionWithANewRequestIdWhenAdmissionRefusesAndStoreNothing() {
        ConversationEntry answer = entryService.append(
                workspace.getId(), main().getId(), ConversationLedgerFixtures.hephaestus("Your review held up."));
        ask(UUID.randomUUID(), "The first question", null).expectStatus().isOk().expectBody(Void.class);
        switchHephaestusOff();
        UUID newInMain = UUID.randomUUID();
        UUID newInThread = UUID.randomUUID();

        expectRefusedAsUnavailable(ask(newInMain, "A new question", null));
        expectRefusedAsUnavailable(ask(newInThread, "A new reply", answer.getId()));

        assertThat(turnRepository.findByWorkspaceIdAndRequestId(workspace.getId(), newInMain.toString()))
                .isEmpty();
        assertThat(turnRepository.findByWorkspaceIdAndRequestId(workspace.getId(), newInThread.toString()))
                .isEmpty();
    }

    @Test
    void shouldReturnTheErasedQuestionWithoutItsWordsWhenARetryReusesItsRequestIdAndAdmissionRefusesNow() {
        UUID requestId = UUID.randomUUID();
        ask(requestId, "Asked before the delete", null).expectStatus().isOk().expectBody(Void.class);
        ConversationTurn stored = turnRepository
                .findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString())
                .orElseThrow();
        write("DELETE", "", null).expectStatus().isNoContent().expectBody(Void.class);
        ConversationTurn.Status statusBeforeTheRetry =
                turnRepository.findById(stored.getId()).orElseThrow().getStatus();
        switchHephaestusOff();

        ask(requestId, "Asked before the delete", null)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.turn.id")
                .isEqualTo(stored.getId().toString())
                .jsonPath("$.question.deleted")
                .isEqualTo(true)
                .consumeWith(result -> assertThat(
                                new String(Objects.requireNonNull(result.getResponseBody()), StandardCharsets.UTF_8))
                        .doesNotContain("Asked before the delete"));

        ConversationTurn after = turnRepository
                .findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString())
                .orElseThrow();
        assertThat(after.getId()).isEqualTo(stored.getId());
        assertThat(after.getStatus()).isEqualTo(statusBeforeTheRetry);
    }

    private void expectRequestIdReused(WebTestClient.ResponseSpec response) {
        response.expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.CONVERSATION_REJECTED.uri().toString())
                .jsonPath("$.label.code")
                .isEqualTo("conversation.rejected.request-id-reused");
    }

    /** The turn that the request id stored, and nothing else: no second turn, and the stored words as they were. */
    private void assertOnlyTheFirstQuestionIsStored(UUID requestId, UUID storedTurnId, String storedText) {
        ConversationTurn stored = turnRepository
                .findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString())
                .orElseThrow();
        assertThat(stored.getId()).isEqualTo(storedTurnId);
        assertThat(turnRepository.findByWorkspaceIdAndConversationIdAndStatus(
                        workspace.getId(), stored.getConversationId(), ConversationTurn.Status.QUEUED))
                .extracting(ConversationTurn::getId)
                .containsExactly(storedTurnId);
        assertThat(entryRepository.findStimulus(workspace.getId(), storedTurnId).getText())
                .isEqualTo(storedText);
    }

    private static ConversationAnchors.Anchor work(UUID team, String item) {
        return new ConversationAnchors.Anchor(ConversationAnchors.Kind.WORK_ITEM, item, "version-1", team);
    }

    private ConversationTurnService.Submission submitAnchored(
            UUID requestId, String text, List<ConversationAnchors.Anchor> anchors) {
        return turns.submit(
                workspace.getId(),
                main().getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP, text, requestId.toString(), null, null, anchors, false));
    }

    @Test
    void shouldRefuseAReusedRequestIdWhenTheTextDiffersAndStoreNothing() {
        UUID requestId = UUID.randomUUID();
        ask(requestId, "Did the review hold up?", null).expectStatus().isOk().expectBody(Void.class);
        ConversationTurn stored = turnRepository
                .findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString())
                .orElseThrow();

        expectRequestIdReused(ask(requestId, "Which practice should I work on first?", null));

        assertOnlyTheFirstQuestionIsStored(requestId, stored.getId(), "Did the review hold up?");
    }

    @Test
    void shouldRefuseAReusedRequestIdWhenTheAnchorsDifferAndStoreNothing() {
        UUID team = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        ConversationTurnService.Submission first =
                submitAnchored(requestId, "What does this show?", List.of(work(team, "101")));

        expectRequestIdReused(ask(requestId, "What does this show?", null, List.of(work(team, "202"))));
        expectRequestIdReused(ask(requestId, "What does this show?", null));

        assertOnlyTheFirstQuestionIsStored(requestId, first.turn().getId(), "What does this show?");
        assertThat(ConversationAnchors.of(
                        turnRepository.findById(first.turn().getId()).orElseThrow()))
                .containsExactly(work(team, "101"));
    }

    @Test
    void shouldRefuseAReusedRequestIdWhenTheFirstQuestionHadNoAnchorsAndTheRetryHasOne() {
        UUID requestId = UUID.randomUUID();
        ask(requestId, "What does this show?", null).expectStatus().isOk().expectBody(Void.class);
        ConversationTurn stored = turnRepository
                .findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString())
                .orElseThrow();

        expectRequestIdReused(ask(requestId, "What does this show?", null, List.of(work(UUID.randomUUID(), "101"))));

        assertOnlyTheFirstQuestionIsStored(requestId, stored.getId(), "What does this show?");
    }

    @Test
    void shouldReturnTheStoredQuestionWhenARetryRepeatsItsTextAndAnchors() {
        UUID team = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        ConversationTurnService.Submission first =
                submitAnchored(requestId, "What does this show?", List.of(work(team, "101")));

        ask(requestId, "What does this show?", null, List.of(work(team, "101")))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.turn.id")
                .isEqualTo(first.turn().getId().toString())
                .jsonPath("$.question.text")
                .isEqualTo("What does this show?");

        assertOnlyTheFirstQuestionIsStored(requestId, first.turn().getId(), "What does this show?");
    }

    /** A submit that reaches the lookup under the conversation's lock, as a concurrent request does, compares too. */
    @Test
    void shouldRefuseASubmitWhoseRequestIdTheLockedConversationAlreadyHoldsForOtherWordsOrAnchors() {
        UUID team = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        ConversationTurnService.Submission first =
                submitAnchored(requestId, "What does this show?", List.of(work(team, "101")));

        assertThat(submitAnchored(requestId, "What does this show?", List.of(work(team, "101"))))
                .satisfies(repeat -> {
                    assertThat(repeat.created()).isFalse();
                    assertThat(repeat.turn().getId()).isEqualTo(first.turn().getId());
                });
        assertThatThrownBy(() -> submitAnchored(requestId, "Another question", List.of(work(team, "101"))))
                .isInstanceOfSatisfying(
                        ConversationRejectedException.class,
                        rejected -> assertThat(rejected.reason())
                                .isEqualTo(ConversationRejectedException.Reason.REQUEST_ID_REUSED));
        assertThatThrownBy(() -> submitAnchored(requestId, "What does this show?", List.of(work(team, "202"))))
                .isInstanceOfSatisfying(
                        ConversationRejectedException.class,
                        rejected -> assertThat(rejected.reason())
                                .isEqualTo(ConversationRejectedException.Reason.REQUEST_ID_REUSED));

        assertOnlyTheFirstQuestionIsStored(requestId, first.turn().getId(), "What does this show?");
    }

    @Test
    void shouldRefuseAReusedRequestIdOfAThreadReplyWhenTheTextDiffersAndStoreNothing() {
        ConversationEntry answer = entryService.append(
                workspace.getId(), main().getId(), ConversationLedgerFixtures.hephaestus("Your review held up."));
        UUID requestId = UUID.randomUUID();
        ask(requestId, "Why did it hold up?", answer.getId())
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        ConversationTurn stored = turnRepository
                .findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString())
                .orElseThrow();

        expectRequestIdReused(ask(requestId, "Who reviewed it?", answer.getId()));

        assertOnlyTheFirstQuestionIsStored(requestId, stored.getId(), "Why did it hold up?");
    }

    @Test
    void shouldRefuseAMainQuestionRequestIdReusedAsAThreadReplyAndStoreNothing() {
        ConversationEntry answer = entryService.append(
                workspace.getId(), main().getId(), ConversationLedgerFixtures.hephaestus("Your review held up."));
        UUID requestId = UUID.randomUUID();
        ask(requestId, "Did the review hold up?", null).expectStatus().isOk().expectBody(Void.class);
        ConversationTurn stored = turnRepository
                .findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString())
                .orElseThrow();

        expectRequestIdReused(ask(requestId, "Did the review hold up?", answer.getId()));

        assertOnlyTheFirstQuestionIsStored(requestId, stored.getId(), "Did the review hold up?");
        assertThat(conversationRepository.findByWorkspaceIdAndParentEntryId(workspace.getId(), answer.getId()))
                .isEmpty();
    }

    @Test
    void shouldRefuseAThreadReplyRequestIdReusedAsAMainQuestionAndStoreNothing() {
        ConversationEntry answer = entryService.append(
                workspace.getId(), main().getId(), ConversationLedgerFixtures.hephaestus("Your review held up."));
        UUID requestId = UUID.randomUUID();
        ask(requestId, "Why did it hold up?", answer.getId())
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        ConversationTurn stored = turnRepository
                .findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString())
                .orElseThrow();

        expectRequestIdReused(ask(requestId, "Why did it hold up?", null));

        assertOnlyTheFirstQuestionIsStored(requestId, stored.getId(), "Why did it hold up?");
        assertThat(turnRepository.findByWorkspaceIdAndConversationIdAndStatus(
                        workspace.getId(), main().getId(), ConversationTurn.Status.QUEUED))
                .isEmpty();
    }

    @Test
    void shouldReturnTheErasedQuestionWithoutItsWordsWhenARetryWithOtherWordsReusesItsRequestId() {
        UUID requestId = UUID.randomUUID();
        ConversationTurnService.Submission first = submitAnchored(requestId, "Asked before the take-back", List.of());
        write("DELETE", "/entries/" + first.question().getId(), null)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        ask(requestId, "Words that the server never stored", null)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body)
                        .doesNotContain("Asked before the take-back")
                        .doesNotContain("Words that the server never stored")
                        .contains("\"deleted\":true"));

        assertThat(turnRepository
                        .findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString())
                        .orElseThrow()
                        .getId())
                .isEqualTo(first.turn().getId());
        assertThat(entryRepository
                        .findStimulus(workspace.getId(), first.turn().getId())
                        .getText())
                .isEmpty();
    }

    @Test
    void shouldRefuseARetryOfAnErasedQuestionWhoseAnchorsDifferAndStoreNothing() {
        UUID team = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        ConversationTurnService.Submission first =
                submitAnchored(requestId, "What does this show?", List.of(work(team, "101")));
        write("DELETE", "/entries/" + first.question().getId(), null)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        // The words are gone, but the anchors are ids and still tell another message from a repeat.
        expectRequestIdReused(ask(requestId, "What does this show?", null, List.of(work(team, "202"))));

        assertThat(turnRepository
                        .findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString())
                        .orElseThrow()
                        .getId())
                .isEqualTo(first.turn().getId());
        assertThat(ConversationAnchors.of(
                        turnRepository.findById(first.turn().getId()).orElseThrow()))
                .containsExactly(work(team, "101"));
    }

    /** A turn as the API sends it, so a test can tell an absent property from a null one. */
    private static final ParameterizedTypeReference<Map<String, Object>> TURN_JSON =
            new ParameterizedTypeReference<>() {};

    @Test
    void shouldSayInEveryReadOfATurnWhetherItWaitsForAFreeHephaestus() {
        // The suite's deployment has one Hephaestus slot (application-test.yml), and the started turn takes it.
        ConversationTurnService.Submission first = submit(main(), "What did the review say?");
        assertThat(claims.claimNext()).isPresent();
        UUID parent = first.question().getId();
        UUID waits = UUID.randomUUID();
        UUID followsUp = UUID.randomUUID();

        ask(waits, "And this one?", parent)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.turn.waitingFor")
                .isEqualTo("CAPACITY");
        ask(followsUp, "And after that?", parent)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.turn.status")
                .isEqualTo("QUEUED")
                .jsonPath("$.turn")
                .value(
                        TURN_JSON,
                        turn -> assertThat(turn)
                                .as("it waits for the question before it, and zod refuses a null")
                                .doesNotContainKey("waitingFor"));
        UUID waiting = turnRepository
                .findByWorkspaceIdAndRequestId(workspace.getId(), waits.toString())
                .orElseThrow()
                .getId();
        UUID followUp = turnRepository
                .findByWorkspaceIdAndRequestId(workspace.getId(), followsUp.toString())
                .orElseThrow()
                .getId();

        get("").jsonPath("$.activeTurns[?(@.waitingFor == 'CAPACITY')].id")
                .isEqualTo(waiting.toString())
                .jsonPath("$.activeTurns[?(@.id == '" + followUp + "')]")
                .value(
                        new ParameterizedTypeReference<List<Map<String, Object>>>() {},
                        found -> assertThat(found)
                                .singleElement()
                                .satisfies(turn -> assertThat(turn).doesNotContainKey("waitingFor")));
        write("PATCH", "/turns/" + followUp + "/status", Map.of("status", "STOPPED"))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$")
                .value(
                        TURN_JSON,
                        turn -> assertThat(turn)
                                .containsEntry("status", "STOPPED")
                                .doesNotContainKey("waitingFor"));
    }

    @Test
    void shouldSayWhileATurnRunsThatItStartsAndHowManyAttemptsItMayTake() {
        submit(main(), "What did the review say?");
        ConversationTurn running = claims.claimNext().orElseThrow();

        get("").jsonPath("$.activeTurns[0].phase")
                .isEqualTo("STARTING")
                .jsonPath("$.activeTurns[0].maxAttempts")
                .isEqualTo(ConversationTurn.MAX_ATTEMPTS);
        write("PATCH", "/turns/" + running.getId() + "/status", Map.of("status", "STOPPED"))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$")
                .value(
                        TURN_JSON,
                        turn -> assertThat(turn)
                                .containsEntry("status", "STOPPED")
                                .doesNotContainKey("phase")
                                .doesNotContainKey("failureReason"));
    }

    @Test
    void shouldOpenAThreadAndCountItsRepliesWhenTheDeveloperRepliesToAMessage() {
        ConversationTurnService.Submission question = submit(main(), "What is a good pull request description?");
        UUID parent = question.question().getId();

        ask(UUID.randomUUID(), "And for a small fix?", parent)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.turn.parentEntryId")
                .isEqualTo(parent.toString())
                .jsonPath("$.question.parentEntryId")
                .isEqualTo(parent.toString());

        Conversation thread = conversationRepository
                .findByWorkspaceIdAndParentEntryId(workspace.getId(), parent)
                .orElseThrow();
        get("/entries")
                .jsonPath("$.content[0].id")
                .isEqualTo(parent.toString())
                .jsonPath("$.content[0].thread.conversationId")
                .isEqualTo(thread.getId().toString())
                .jsonPath("$.content[0].thread.replyCount")
                .isEqualTo(1);
        get("/entries/" + parent + "/thread")
                .jsonPath("$.parent.id")
                .isEqualTo(parent.toString())
                .jsonPath("$.conversationId")
                .isEqualTo(thread.getId().toString())
                .jsonPath("$.replies.content[0].text")
                .isEqualTo("And for a small fix?");
        get("").jsonPath("$.activeTurns.length()")
                .isEqualTo(2)
                .jsonPath("$.threads[0].parentEntryId")
                .isEqualTo(parent.toString());
    }

    @Test
    void shouldPageUpwardWhenOlderMessagesExist() {
        Conversation main = main();
        ConversationEntry first =
                entryService.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("One"));
        ConversationEntry second =
                entryService.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Two"));
        ConversationEntry third =
                entryService.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Three"));

        get("/entries?size=2")
                .jsonPath("$.content[*].id")
                .isEqualTo(List.of(second.getId().toString(), third.getId().toString()))
                .jsonPath("$.nextCursor")
                .isEqualTo(String.valueOf(second.getSeq()));
        get("/entries?size=2&cursor=" + second.getSeq())
                .jsonPath("$.content[*].id")
                .isEqualTo(List.of(first.getId().toString()))
                .jsonPath("$.nextCursor")
                .doesNotExist();
    }

    @Test
    void shouldRefuseACursorThatIsNotAPosition() {
        client.get()
                .uri("/workspaces/ask-api/conversation/entries?cursor=not-a-position")
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .exchange()
                .expectStatus()
                .isBadRequest();
    }

    @Test
    void shouldShowHephaestusMessagesWithTheFeedbackTheyShowedWhenToolResultsWereStored() {
        ConversationTurnService.Submission question = submit(main(), "What did the review say?");
        ConversationTurn running = claims.claimNext().orElseThrow();
        UUID shown = UUID.randomUUID();
        UUID refused = UUID.randomUUID();
        ObjectNode shownCall = JsonNodeFactory.instance
                .objectNode()
                .put("feedbackId", shown.toString())
                .put("text", "Name why.");
        ObjectNode refusedCall = JsonNodeFactory.instance
                .objectNode()
                .put("feedbackId", refused.toString())
                .put("text", "Not admitted.");
        turns.end(
                running.getWorkspaceId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.toolCall(
                                        ConversationLedgerFixtures.piId(), "call-shown", "show_feedback", shownCall),
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(),
                                        "call-shown",
                                        "show_feedback",
                                        "Shown",
                                        false),
                                ConversationLedgerFixtures.toolCall(
                                        ConversationLedgerFixtures.piId(),
                                        "call-refused",
                                        "show_feedback",
                                        refusedCall),
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(), "call-refused", "show_feedback", "No", true),
                                ConversationLedgerFixtures.toolCall(
                                        ConversationLedgerFixtures.piId(),
                                        "call-fetch",
                                        "fetch_context",
                                        JsonNodeFactory.instance.objectNode().put("path", "results.json")),
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(), "call-fetch", "fetch_context", "{}", false),
                                ConversationLedgerFixtures.answer(
                                        ConversationLedgerFixtures.piId(), "That is all I saw.")),
                        null,
                        null));

        get("/entries")
                .jsonPath("$.content[*].kind")
                .isEqualTo(List.of("USER", "ANSWER", "ANSWER"))
                .jsonPath("$.content[0].id")
                .isEqualTo(question.question().getId().toString())
                .jsonPath("$.content[1].text")
                .isEqualTo("")
                .jsonPath("$.content[1].links.length()")
                .isEqualTo(1)
                .jsonPath("$.content[1].links[0].kind")
                .isEqualTo("FEEDBACK")
                .jsonPath("$.content[1].links[0].id")
                .isEqualTo(shown.toString())
                // Feedback the developer cannot read keeps only its kind and id: no words, practice or item.
                .jsonPath("$.content[1].links[0].available")
                .isEqualTo(false)
                .jsonPath("$.content[1].links[0].text")
                .doesNotExist()
                .jsonPath("$.content[1].links[0].practiceSlug")
                .doesNotExist()
                .jsonPath("$.content[1].links[0].itemId")
                .doesNotExist()
                .jsonPath("$.content[2].text")
                .isEqualTo("That is all I saw.");
    }

    @Test
    void shouldSayWhatTheAnswerOpenedAndCouldNotOpenWithoutAPathOrATool() {
        submit(main(), "Why did my review say that?");
        ConversationTurn running = claims.claimNext().orElseThrow();
        F f = new F();
        turns.end(
                running.getWorkspaceId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                f.call(
                                        "call-read",
                                        "read",
                                        "path",
                                        "/workspace/work/inputs/context/results_history.json"),
                                f.result("call-read", "read", false),
                                f.call("call-load", "load_context", "path", "repos/github.com/acme/api@main"),
                                f.result("call-load", "load_context", true),
                                f.call("call-search", "search_conversation", "query", "verify"),
                                f.result("call-search", "search_conversation", false),
                                ConversationLedgerFixtures.answer(
                                        ConversationLedgerFixtures.piId(), "Your last review found no test.")),
                        null,
                        null));

        get("/entries")
                .jsonPath("$.content[0].used")
                .doesNotExist()
                .jsonPath("$.content[-1:].text")
                .isEqualTo(List.of("Your last review found no test."))
                .jsonPath("$.content[-1:].used.recorded")
                .isEqualTo(List.of(true))
                .jsonPath("$.content[-1:].used.read[*].kind")
                .isEqualTo(List.of("CONTEXT_DOCUMENT", "CONVERSATION_SEARCH"))
                .jsonPath("$.content[-1:].used.read[0].document")
                .isEqualTo(List.of("RESULTS_HISTORY"))
                .jsonPath("$.content[-1:].used.couldNotCheck[0].kind")
                .isEqualTo(List.of("REPOSITORY"))
                .jsonPath("$.content[-1:].used.couldNotCheck[0].count")
                .isEqualTo(List.of(1))
                .jsonPath("$.content[-1:].used.cited")
                .isEqualTo(List.of(false))
                .jsonPath("$.content[-1:].used.askedFromPage")
                .isEqualTo(List.of(false));
        get("/entries")
                .consumeWith(result -> assertThat(
                                new String(Objects.requireNonNull(result.getResponseBody()), StandardCharsets.UTF_8))
                        .doesNotContain("acme"));
    }

    @Test
    void shouldShowOneDisclosureWhenAnAnswersMessagesSpanPages() {
        submit(main(), "Which documents did you check?");
        ConversationTurn running = claims.claimNext().orElseThrow();
        F f = new F();
        turns.end(
                running.getWorkspaceId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.answer(
                                        ConversationLedgerFixtures.piId(), "I will check your observations."),
                                f.call("read", "read", "path", "inputs/context/results_history.json"),
                                f.result("read", "read", false),
                                ConversationLedgerFixtures.answer(
                                        ConversationLedgerFixtures.piId(), "I checked your observations.")),
                        null,
                        null));

        var answers = entryRepository.findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                running.getWorkspaceId(), running.getId(), ConversationEntry.Kind.ANSWER);
        String cursor = String.valueOf(answers.getLast().getSeq());
        get("/entries?size=1")
                .jsonPath("$.content[0].text")
                .isEqualTo("I checked your observations.")
                .jsonPath("$.content[0].used.read[0].document")
                .isEqualTo("RESULTS_HISTORY")
                .jsonPath("$.content[0].used.cited")
                .isEqualTo(false)
                .jsonPath("$.nextCursor")
                .isEqualTo(cursor);

        get("/entries?size=1&cursor=" + cursor)
                .jsonPath("$.content[0].text")
                .isEqualTo("I will check your observations.")
                .jsonPath("$.content[0].used")
                .doesNotExist();
    }

    @Test
    void shouldKeepTheReceiptWhenTheLastToolCallShowsNothing() {
        ConversationTurn running = started(submit(main(), "What did my review say?"));
        F f = new F();
        UUID feedbackId = UUID.randomUUID();
        turns.stop(running.getWorkspaceId(), running.getId());
        turns.end(
                running.getWorkspaceId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.STOPPED,
                        List.of(
                                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "I checked."),
                                ConversationLedgerFixtures.toolCall(
                                        ConversationLedgerFixtures.piId(),
                                        "refused",
                                        "show_feedback",
                                        JsonNodeFactory.instance
                                                .objectNode()
                                                .put("feedbackId", feedbackId.toString())
                                                .put("text", "Feedback the tool refused.")),
                                f.result("refused", "show_feedback", true)),
                        null,
                        null));

        var answers = entryRepository.findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                running.getWorkspaceId(), running.getId(), ConversationEntry.Kind.ANSWER);
        assertThat(answers).hasSize(2);
        get("/entries")
                .jsonPath("$.content[*].kind")
                .isEqualTo(List.of("USER", "ANSWER"))
                .jsonPath("$.content[1].text")
                .isEqualTo("I checked.")
                .jsonPath("$.content[1].used.cited")
                .isEqualTo(false);
        get("/entries?size=1&cursor=" + answers.getLast().getSeq())
                .jsonPath("$.content[0].used.cited")
                .isEqualTo(false);
        var live = timeline.liveEntry(
                running.getWorkspaceId(),
                accountId(developer),
                answers.getFirst().getId());
        assertThat(live).hasValueSatisfying(entry -> assertThat(entry.used()).isNotNull());
    }

    @Test
    void shouldMarkAnAnswerCitedOnlyWhenTheTimelineShowsALink() {
        ConversationTurn running = started(submit(main(), "What did my review say?"));
        F f = new F();
        turns.end(
                running.getWorkspaceId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.toolCall(
                                        ConversationLedgerFixtures.piId(),
                                        "link",
                                        "show_feedback",
                                        JsonNodeFactory.instance
                                                .objectNode()
                                                .put("feedbackId", " " + UUID.randomUUID())
                                                .put("text", "Feedback with a padded ID.")),
                                f.result("link", "show_feedback", false),
                                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "I checked.")),
                        null,
                        null));

        get("/entries")
                .jsonPath("$.content[*].kind")
                .isEqualTo(List.of("USER", "ANSWER"))
                .jsonPath("$.content[1].used.cited")
                .isEqualTo(false);
    }

    @Test
    void shouldDropTheSearchFromTheReceiptWhenItsResultIsErased() {
        var source = submit(main(), "A message I will remove");
        end(started(source), List.of());
        ConversationTurn running = started(submit(main(), "What did you find?"));
        end(
                running,
                List.of(
                        new F().call("search", "search_conversation", "query", "remove"),
                        ConversationLedgerFixtures.toolResult(
                                ConversationLedgerFixtures.piId(),
                                "search",
                                "search_conversation",
                                "{\"hits\":[{\"entryId\":\"" + source.question().getId() + "\"}]}",
                                false),
                        ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "I checked.")));
        get("/entries").jsonPath("$.content[-1:].used.read[*].kind").isEqualTo(List.of("CONVERSATION_SEARCH"));

        write("DELETE", "/entries/" + source.question().getId(), null)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(entryRepository.findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                        running.getWorkspaceId(), running.getId(), ConversationEntry.Kind.TOOL_RESULT))
                .singleElement()
                .satisfies(result -> assertThat(result.isRedacted()).isTrue());
        get("/entries")
                .jsonPath("$.content[-1:].text")
                .isEqualTo(List.of("I checked."))
                .jsonPath("$.content[-1:].used.read[*].kind")
                .isEqualTo(List.of())
                .jsonPath("$.content[-1:].used.couldNotCheck[*].kind")
                .isEqualTo(List.of());
    }

    /** The app hides a link without words, so the answer neither shows it nor counts as cited. */
    @ParameterizedTest
    @ValueSource(strings = {"", " \n\t", "\u00a0\u2007\ufeff"})
    void shouldNotMarkAnAnswerCitedWhenItsLinkHasNoWords(String quotation) {
        ConversationTurn running = started(submit(main(), "What did my review say?"));
        end(
                running,
                List.of(
                        ConversationLedgerFixtures.toolCall(
                                ConversationLedgerFixtures.piId(),
                                "link",
                                "show_feedback",
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("feedbackId", UUID.randomUUID().toString())
                                        .put("text", quotation)),
                        new F().result("link", "show_feedback", false),
                        ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "I checked.")));

        get("/entries")
                .jsonPath("$.content[*].kind")
                .isEqualTo(List.of("USER", "ANSWER"))
                .jsonPath("$.content[1].text")
                .isEqualTo("I checked.")
                .jsonPath("$.content[1].used.cited")
                .isEqualTo(false);
    }

    /** Ends a running turn as done with these entries. */
    private void end(ConversationTurn running, List<JsonNode> appended) {
        turns.end(
                running.getWorkspaceId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, appended, null, null));
    }

    /** One opening call and its result, as the host stores them. */
    private static final class F {
        ObjectNode call(String callId, String tool, String argument, String value) {
            return ConversationLedgerFixtures.toolCall(
                    ConversationLedgerFixtures.piId(),
                    callId,
                    tool,
                    JsonNodeFactory.instance.objectNode().put(argument, value));
        }

        ObjectNode result(String callId, String tool, boolean error) {
            return ConversationLedgerFixtures.toolResult(
                    ConversationLedgerFixtures.piId(), callId, tool, error ? "Not found" : "Done", error);
        }
    }

    @Test
    void shouldNotShowARefusedCallWhenAnotherTurnOnThePageUsedTheSameCallIdSuccessfully() {
        endWithFeedbackCall(started(submit(main(), "First question")), "Shown in the first turn.", false);
        endWithFeedbackCall(started(submit(main(), "Second question")), "Refused in the second turn.", true);

        get("/entries")
                // The second answer shows nothing: its only call was refused, so the app does not list it.
                .jsonPath("$.content[*].kind")
                .isEqualTo(List.of("USER", "ANSWER", "USER"))
                .jsonPath("$.content[1].links.length()")
                .isEqualTo(1);
    }

    /** Claims turns until the submitted one starts; a turn of another test that starts first is left running. */
    private ConversationTurn started(ConversationTurnService.Submission submitted) {
        while (true) {
            ConversationTurn claimed = claims.claimNext().orElseThrow();
            if (claimed.getId().equals(submitted.turn().getId())) {
                return claimed;
            }
        }
    }

    /** Ends the turn with one {@code show_feedback} call named {@code call-1}, whose result is an error or not. */
    private void endWithFeedbackCall(ConversationTurn running, String text, boolean refused) {
        turns.end(
                running.getWorkspaceId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.toolCall(
                                        ConversationLedgerFixtures.piId(),
                                        "call-1",
                                        "show_feedback",
                                        JsonNodeFactory.instance
                                                .objectNode()
                                                .put(
                                                        "feedbackId",
                                                        UUID.randomUUID().toString())
                                                .put("text", text)),
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(),
                                        "call-1",
                                        "show_feedback",
                                        "Result",
                                        refused)),
                        null,
                        null));
    }

    @Test
    void shouldStopTheTurnWhenTheDeveloperStopsIt() {
        ConversationTurnService.Submission question = submit(main(), "Explain my review.");
        UUID turnId = question.turn().getId();

        write("PATCH", "/turns/" + turnId + "/status", Map.of("status", "RUNNING"))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        write("PATCH", "/turns/" + turnId + "/status", Map.of("status", "STOPPED"))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("STOPPED");

        assertThat(turnRepository.findById(turnId).orElseThrow().getStatus())
                .isEqualTo(ConversationTurn.Status.STOPPED);
        get("/entries")
                .jsonPath("$.content[0].id")
                .isEqualTo(question.question().getId().toString())
                .jsonPath("$.content[0].turnStatus")
                .isEqualTo("STOPPED")
                .jsonPath("$.content[0].turnError")
                .doesNotExist();
    }

    @Test
    void shouldCarryTheOutcomeOfItsTurnOnTheQuestionWhenTheTurnFailed() {
        ConversationTurnService.Submission question = submit(main(), "Explain my review.");
        ConversationTurn running = claims.claimNext().orElseThrow();
        turns.end(
                running.getWorkspaceId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.FAILED,
                        List.of(),
                        null,
                        "Hephaestus could not finish this reply. Try again."));

        get("/entries")
                .jsonPath("$.content[0].id")
                .isEqualTo(question.question().getId().toString())
                .jsonPath("$.content[0].turnStatus")
                .isEqualTo("FAILED")
                .jsonPath("$.content[0].turnError")
                .isEqualTo("Hephaestus could not finish this reply. Try again.");
    }

    @Test
    void shouldSetAndClearTheVoteWhenTheDeveloperRatesHephaestusMessage() {
        Conversation main = main();
        ConversationEntry answer =
                entryService.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Hi"));
        ConversationTurnService.Submission question = submit(main, "Hello?");

        write("PUT", "/entries/" + answer.getId() + "/vote", Map.of("vote", "HELPFUL"))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.vote")
                .isEqualTo("HELPFUL");
        assertThat(entryRepository.findById(answer.getId()).orElseThrow().getVote())
                .isEqualTo(ConversationEntry.Vote.HELPFUL);

        write("DELETE", "/entries/" + answer.getId() + "/vote", null)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.vote")
                .doesNotExist();
        assertThat(entryRepository.findById(answer.getId()).orElseThrow().getVote())
                .isNull();

        write("PUT", "/entries/" + question.question().getId() + "/vote", Map.of("vote", "HELPFUL"))
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.CONVERSATION_REJECTED.uri().toString())
                .jsonPath("$.detail")
                .isEqualTo(ConversationRejectedException.Reason.NOT_VOTABLE.userMessage());
    }

    /** A retry of the same rating, such as after a lost response, gives the same answer and adds no entry. */
    @Test
    void shouldKeepOneVoteWhenTheSameRatingOrItsRemovalIsSentTwice() {
        Conversation main = main();
        ConversationEntry answer =
                entryService.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Hi"));
        List<UUID> entries = storedEntryIds();

        for (int sent = 0; sent < 2; sent++) {
            write("PUT", "/entries/" + answer.getId() + "/vote", Map.of("vote", "HELPFUL"))
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.vote")
                    .isEqualTo("HELPFUL");
            assertThat(entryRepository.findById(answer.getId()).orElseThrow().getVote())
                    .isEqualTo(ConversationEntry.Vote.HELPFUL);
        }
        for (int sent = 0; sent < 2; sent++) {
            write("DELETE", "/entries/" + answer.getId() + "/vote", null)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.vote")
                    .doesNotExist();
            assertThat(entryRepository.findById(answer.getId()).orElseThrow().getVote())
                    .isNull();
        }
        assertThat(storedEntryIds()).containsExactlyInAnyOrderElementsOf(entries);
    }

    private List<UUID> storedEntryIds() {
        return entryRepository.findAll().stream()
                .filter(entry -> entry.getWorkspaceId().equals(workspace.getId()))
                .map(ConversationEntry::getId)
                .toList();
    }

    @Test
    void shouldAnswerARepeatedQuestionAndAVoteByWhatTheDeletedConversationStillHolds() {
        Conversation main = main();
        ConversationEntry answer =
                entryService.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Hi"));
        UUID requestId = UUID.randomUUID();
        ask(requestId, "Asked before the delete", null).expectStatus().isOk().expectBody(Void.class);
        write("DELETE", "", null).expectStatus().isNoContent().expectBody(Void.class);

        // A client that lost the response sends the same request again: its question was stored, and is erased now.
        ask(requestId, "Asked before the delete", null)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.question.deleted")
                .isEqualTo(true)
                .jsonPath("$.question.text")
                .isEqualTo("")
                .jsonPath("$.turn.status")
                .isEqualTo("STOPPED");
        write("PUT", "/entries/" + answer.getId() + "/vote", Map.of("vote", "HELPFUL"))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        write("GET", "/entries/" + answer.getId() + "/thread", null)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldReturnTheFirstSubmissionWhenAThreadQuestionIsRepeatedAfterTheDeletion() {
        Conversation main = main();
        ConversationEntry answer =
                entryService.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Hi"));
        UUID requestId = UUID.randomUUID();
        ask(requestId, "Asked in a thread", answer.getId())
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        write("DELETE", "", null).expectStatus().isNoContent().expectBody(Void.class);

        ask(requestId, "Asked in a thread", answer.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.question.requestId")
                .isEqualTo(requestId.toString())
                .jsonPath("$.question.deleted")
                .isEqualTo(true)
                .jsonPath("$.question.text")
                .isEqualTo("")
                .jsonPath("$.turn.parentEntryId")
                .isEqualTo(answer.getId().toString());
        // A new question has no thread to go to: the parent is gone with the conversation.
        ask(UUID.randomUUID(), "A new reply", answer.getId())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldEraseTheMessageAndStopItsTurnWhenTheDeveloperDeletesTheirQuestion() {
        Conversation main = main();
        ConversationEntry answer =
                entryService.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Hi"));
        ConversationTurnService.Submission question = submit(main, "Never mind this.");

        write("DELETE", "/entries/" + question.question().getId(), null)
                .expectStatus()
                .isNoContent()
                .expectHeader()
                .valueEquals("X-Conversation-Scope-Epoch", "1")
                .expectBody(Void.class);

        ConversationEntry deleted =
                entryRepository.findById(question.question().getId()).orElseThrow();
        assertThat(deleted.isRedacted()).isTrue();
        assertThat(deleted.getText()).isEmpty();
        assertThat(turnRepository
                        .findById(question.turn().getId())
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(ConversationTurn.Status.STOPPED);
        get("/entries")
                .jsonPath("$.content[1].deleted")
                .isEqualTo(true)
                .jsonPath("$.content[1].text")
                .isEqualTo("");
        write("DELETE", "/entries/" + answer.getId(), null)
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo(ConversationRejectedException.Reason.NOT_DELETABLE.userMessage())
                .jsonPath("$.type")
                .isEqualTo(ProblemType.CONVERSATION_REJECTED.uri().toString())
                .jsonPath("$.label.code")
                .isEqualTo("conversation.rejected.not-deletable");
    }

    @Test
    void shouldNameTheScopeItReadInOnEveryReadOfTheConversation() {
        Conversation main = main();
        ConversationEntry answer =
                entryService.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Hi"));
        ConversationTurnService.Submission question = submit(main, "Never mind this.");
        List<String> reads = List.of("", "/entries", "/entries/" + answer.getId() + "/thread");

        reads.forEach(read -> assertThat(scopeEpochOf(read)).as(read).isEqualTo("0"));

        write("DELETE", "/entries/" + question.question().getId(), null)
                .expectStatus()
                .isNoContent();

        reads.forEach(read -> assertThat(scopeEpochOf(read)).as(read).isEqualTo("1"));
        get("").jsonPath("$.scopeEpoch").isEqualTo(1);
    }

    @Test
    void shouldDeleteTheWholeConversationAndShowItEmptyWhenTheDeveloperDeletesIt() {
        Conversation main = main();
        entryService.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Hi"));
        ConversationTurnService.Submission question = submit(main, "Never mind this.");

        write("DELETE", "", null)
                .expectStatus()
                .isNoContent()
                .expectHeader()
                .valueEquals("X-Conversation-Scope-Epoch", "1")
                .expectBody(Void.class);

        assertThat(entryRepository
                        .findById(question.question().getId())
                        .orElseThrow()
                        .isRedacted())
                .isTrue();
        assertThat(turnRepository
                        .findById(question.turn().getId())
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(ConversationTurn.Status.STOPPED);
        get("/entries").jsonPath("$.content").isEmpty();
        write("DELETE", "", null)
                .expectStatus()
                .isNoContent()
                .expectHeader()
                .valueEquals("X-Conversation-Scope-Epoch", "1")
                .expectBody(Void.class);
        ConversationTurnService.Submission later = submit(main, "Asked after the delete");
        write("DELETE", "/entries/" + later.question().getId(), null)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        write("DELETE", "/entries/" + later.question().getId(), null)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        get("/entries")
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].id")
                .isEqualTo(later.question().getId().toString())
                .jsonPath("$.content[0].deleted")
                .isEqualTo(true);
    }

    @Test
    void shouldAnswerNotFoundWhenTheDeveloperDeletesTheConversationOfAnUnknownWorkspace() {
        client.delete()
                .uri("/workspaces/no-such-workspace/conversation")
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    private @Nullable String scopeEpochOf(String path) {
        return client.get()
                .uri("/workspaces/ask-api/conversation" + path)
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Void.class)
                .getResponseHeaders()
                .getFirst("X-Conversation-Scope-Epoch");
    }

    @Test
    void shouldDeleteWhileALiveClientIsStalledInTheMiddleOfAnEvent() throws IOException {
        String removed = "Words at the end of the stalled message";
        var main = main();
        try (var slow = new Socket()) {
            slow.setReceiveBufferSize(1_024);
            var reader = openLiveStream(slow);
            assertThat(reader.readLine()).startsWith("data:");
            assertThat(reader.readLine()).isEmpty();

            // The event is larger than the socket buffers. Read its first line, then stop receiving mid-frame.
            var entry = entryService.append(
                    workspace.getId(),
                    main.getId(),
                    new ConversationEntryDraft(
                            ConversationEntry.Kind.USER,
                            ConversationEntry.Surface.APP,
                            " ".repeat(6_000_000) + removed,
                            null,
                            null,
                            null,
                            null));
            assertThat(reader.readLine()).isEqualTo("event:entry");
            assertTimeout(
                    Duration.ofSeconds(3),
                    () -> write("DELETE", "/entries/" + entry.getId(), null)
                            .expectStatus()
                            .isNoContent()
                            .expectHeader()
                            .valueEquals("X-Conversation-Scope-Epoch", "1"));

            var tail = new StringWriter();
            try {
                reader.transferTo(tail);
            } catch (SocketException reset) {
                // The server can reset the socket to discard the pending output.
            }
            assertThat(tail.toString()).doesNotContain(removed, "\n\n");
        }
        try (var fresh = new Socket()) {
            var snapshot = openLiveStream(fresh);
            assertThat(snapshot.readLine()).contains("\"scopeEpoch\":1").doesNotContain(removed);
        }
        get("/entries")
                .jsonPath("$.content[0].deleted")
                .isEqualTo(true)
                .jsonPath("$.content[0].text")
                .isEqualTo("");
    }

    /** B12: a revocation mid-stream stops later frames and closes the stream; a reconnect gives the uniform 404. */
    @Test
    void shouldSendNoLaterFrameAndCloseTheStreamWhenTheDeveloperLeavesTheWorkspace() throws IOException {
        var main = main();
        try (var socket = new Socket()) {
            var reader = openLiveStream(socket);
            assertThat(reader.readLine()).startsWith("data:");
            assertThat(reader.readLine()).isEmpty();

            workspaceMembershipService.leave(workspace.getId(), accountId(developer));
            entryService.append(
                    workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Words after the leave"));

            var tail = new StringWriter();
            reader.transferTo(tail);
            assertThat(tail.toString()).doesNotContain("Words after the leave", "event:");
        }
        client.get()
                .uri("/workspaces/ask-api/conversation/events")
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .accept(MediaType.TEXT_EVENT_STREAM)
                .exchange()
                .expectStatus()
                .isNotFound()
                .returnResult(Void.class);
    }

    /**
     * B12: hiding one's public activity takes away no access (ADR 0051, ADR 0093), so a hidden member's stream opens and
     * sends their frames, as the reads answer them.
     */
    @Test
    void shouldStreamTheConversationOfAMemberWhoHidThemselves() throws IOException {
        var main = main();
        workspaceMembershipService.updateMemberVisibility(workspace.getId(), accountId(developer), true);
        try (var socket = new Socket()) {
            var reader = openLiveStream(socket);
            assertThat(reader.readLine()).startsWith("data:");
            assertThat(reader.readLine()).isEmpty();

            entryService.append(
                    workspace.getId(),
                    main.getId(),
                    ConversationLedgerFixtures.hephaestus("Words for a hidden member"));

            assertThat(reader.readLine()).isEqualTo("event:entry");
            assertThat(reader.readLine()).contains("Words for a hidden member");
        }
    }

    /**
     * B12: a write that holds the workspace row for a moment, as an item event or a settings save does, delays a frame and
     * closes no stream. The frame tries the row without a wait, and tries again once the writer commits.
     */
    @Test
    void shouldSendTheFrameOnTheSameStreamWhenAWriterHoldsTheWorkspaceRowForAMoment() throws Exception {
        var main = main();
        double busy = authorityBusy("busy");
        double retried = authorityBusy("retried");
        try (var socket = new Socket();
                Connection writer = beans.getBean(DataSource.class).getConnection()) {
            var reader = openLiveStream(socket);
            assertThat(reader.readLine()).startsWith("data:");
            assertThat(reader.readLine()).isEmpty();

            writer.setAutoCommit(false);
            try (var lock = writer.prepareStatement("SELECT id FROM workspace WHERE id = ? FOR NO KEY UPDATE")) {
                lock.setLong(1, workspace.getId());
                lock.executeQuery().close();
            }
            entryService.append(
                    workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Words after a held row"));
            Thread.sleep(150); // NOPMD - the held row over time is the case
            // The frame waits between its tries holding nothing: a history writer for the same owner takes the history
            // scope exclusively at once, and no pooled connection is kept.
            assertTimeout(
                    Duration.ofMillis(300),
                    () -> transactions.executeWithoutResult(
                            status -> scopeFence.exclude(workspace.getId(), accountId(developer))));
            Thread.sleep(350); // NOPMD - the held row over time is the case
            writer.commit();

            assertThat(reader.readLine()).isEqualTo("event:entry");
            assertThat(reader.readLine()).contains("Words after a held row");
        }
        // The frame tried again and was sent: no busy answer failed it, so the operators' alert counts none.
        assertThat(authorityBusy("retried")).isGreaterThan(retried);
        assertThat(authorityBusy("busy")).isEqualTo(busy);
    }

    private double authorityBusy(String outcome) {
        return beans.getBean(MeterRegistry.class)
                .get(MentorMetrics.AUTHORITY_BUSY)
                .tag("guard", "workspace")
                .tag("outcome", outcome)
                .counter()
                .count();
    }

    /** B12: a revocation that commits while a frame is on its way waits for that frame's transaction. */
    @Test
    void shouldMakeALeaveWaitForTheFrameThatItsStreamIsSending() throws Exception {
        main();
        ConversationReplicaStreams.revokeWhileSending(
                beans,
                workspace.getId(),
                accountId(developer),
                () -> workspaceMembershipService.leave(workspace.getId(), accountId(developer)));
    }

    private BufferedReader openLiveStream(Socket socket) throws IOException {
        socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
        socket.setSoTimeout(5_000);
        socket.getOutputStream()
                .write(("GET " + ApiPath.PREFIX + "/workspaces/ask-api/conversation/events HTTP/1.0\r\n"
                                + "Accept: text/event-stream\r\nAuthorization: Bearer " + MEMBER + "\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
        var reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        assertThat(reader.readLine()).contains(" 200 ");
        String header;
        do {
            header = reader.readLine();
        } while (header != null && !header.isEmpty());
        assertThat(reader.readLine()).isEqualTo("event:snapshot");
        return reader;
    }

    @Test
    void shouldRefuseTheQuestionAndStoreNothingWhenHephaestusIsOffInTheWorkspace() {
        binding.setEnabled(false);
        bindings.save(binding);
        UUID requestId = UUID.randomUUID();

        ask(requestId, "Are you there?", null)
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.CONVERSATION_REFUSED.uri().toString())
                .jsonPath("$.detail")
                .isEqualTo(ConversationRefusal.UNAVAILABLE.userMessage())
                .jsonPath("$.label.code")
                .isEqualTo("conversation.refused.unavailable")
                .jsonPath("$.label.text")
                .isEqualTo(ConversationRefusal.UNAVAILABLE.userMessage());

        assertThat(turnRepository.findByWorkspaceIdAndRequestId(workspace.getId(), requestId.toString()))
                .isEmpty();
        assertThat(conversationRepository.findMain(workspace.getId(), accountId(developer)))
                .isEmpty();
    }

    @Test
    void shouldNotFindAnotherMembersMessagesWhenTheDeveloperAddressesThem() {
        User colleague = persistUser("ask-colleague");
        ensureMembership(workspace, colleague, WorkspaceRole.MEMBER);
        Conversation theirs = conversations.findOrCreateMain(workspace.getId(), accountId(colleague));
        ConversationEntry answer =
                entryService.append(workspace.getId(), theirs.getId(), ConversationLedgerFixtures.hephaestus("Hi"));
        ConversationTurnService.Submission question = submit(theirs, "Private question");

        write("PUT", "/entries/" + answer.getId() + "/vote", Map.of("vote", "HELPFUL"))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        write("DELETE", "/entries/" + question.question().getId(), null)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        write("PATCH", "/turns/" + question.turn().getId() + "/status", Map.of("status", "STOPPED"))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        client.get()
                .uri("/workspaces/ask-api/conversation/entries/" + answer.getId() + "/thread")
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(parentEntryProblem(answer.getId()))
                .usingRecursiveComparison()
                .ignoringFields("instance", "properties.requestId")
                .isEqualTo(parentEntryProblem(UUID.randomUUID()));

        ConversationEntry untouched = entryRepository.findById(answer.getId()).orElseThrow();
        assertThat(untouched.getVote()).isNull();
        assertThat(entryRepository
                        .findById(question.question().getId())
                        .orElseThrow()
                        .isRedacted())
                .isFalse();
        assertThat(turnRepository
                        .findById(question.turn().getId())
                        .orElseThrow()
                        .getStatus())
                .isEqualTo(ConversationTurn.Status.QUEUED);
    }

    private ProblemDetail parentEntryProblem(UUID entryId) {
        ProblemDetail problem = Objects.requireNonNull(ask(UUID.randomUUID(), "Reply in a thread", entryId)
                .expectStatus()
                .isNotFound()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody());
        problem.setDetail(Objects.requireNonNull(problem.getDetail()).replace(entryId.toString(), "{id}"));
        return problem;
    }
}
