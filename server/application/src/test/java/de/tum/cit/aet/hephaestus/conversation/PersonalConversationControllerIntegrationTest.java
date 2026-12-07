package de.tum.cit.aet.hephaestus.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.agent.catalog.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.agent.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.agent.conversation.web.ConversationController;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.AccountType;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceLifecycleService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Flux;

@TestPropertySource(properties = "hephaestus.mentor.runtime.app-questions-enabled=true")
class PersonalConversationControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String PATH = "/user/conversation";
    private static final String TURN = PATH + "/turns/{id}";
    private static final String EMPTY = """
        {"latestSeq":0,"scopeEpoch":%d,"canAsk":%b,"canDeleteConversation":true,"activeTurns":[],"threads":[]}
        """;

    @Autowired
    private WebTestClient client;

    @Autowired
    private ConversationLedgerNotifications notifications;

    @Autowired
    private ConversationTurnRepository legacyTurns;

    @Autowired
    private ConversationService legacyConversations;

    @Autowired
    private ConversationEntryService legacyEntries;

    @Autowired
    private AppQuestions questions;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelPriceRepository prices;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    private long account;
    private User developer;

    @BeforeEach
    void signIn() {
        developer = persistUser("testuser");
        account = accountId(developer);
    }

    @Nested
    @TestPropertySource(properties = "hephaestus.mentor.runtime.app-questions-enabled=false")
    class AppQuestionsDisabled {

        @Autowired
        private WebTestClient disabledClient;

        @Test
        void shouldRefuseBothGatedWritersAndPreserveWorkspaceHistoryWhenAppQuestionsAreDisabled() {
            setUpPersonalModel();
            ready(account);
            var workspace =
                    createWorkspace("mentor-gate", "Mentor", "mentor-gate", AccountType.ORG, persistUser("mentor"));
            ensureMembership(workspace, developer, WorkspaceRole.MEMBER);
            var main = legacyConversations.findOrCreateMain(workspace.getId(), account);
            var entry = legacyEntries.append(
                    workspace.getId(), main.getId(), ConversationLedgerFixtures.hephaestus("Keep this answer."));
            String workspacePath = "/workspaces/" + workspace.getWorkspaceSlug() + "/conversation";
            ProblemDetail missing = notFound(get(disabledClient, TURN, UUID.randomUUID()));

            get(disabledClient, PATH)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .json(EMPTY.formatted(0, false), JsonCompareMode.STRICT);

            var submission = submit(disabledClient, Map.of("requestId", UUID.randomUUID(), "text", "How do I start?"));
            assertThat(notFound(submission))
                    .usingRecursiveComparison()
                    .ignoringFields("instance", "properties.requestId")
                    .isEqualTo(missing);
            owned(() -> {
                assertThat(jdbc.queryForObject(
                                "SELECT count(*) FROM mentor_message WHERE account_id = ?", Integer.class, account))
                        .isZero();
                assertThat(jdbc.queryForObject(
                                "SELECT count(*) FROM mentor_request WHERE account_id = ?", Integer.class, account))
                        .isZero();
                assertThat(jdbc.queryForObject(
                                "SELECT count(*) FROM mentor_place WHERE account_id = ?", Integer.class, account))
                        .isZero();
            });

            assertThat(notFound(disabledClient
                            .delete()
                            .uri(workspacePath)
                            .headers(TestAuthUtils.withCurrentUser())
                            .exchange()))
                    .usingRecursiveComparison()
                    .ignoringFields("instance", "properties.requestId")
                    .isEqualTo(missing);
            get(disabledClient, workspacePath + "/entries")
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.content[0].id")
                    .isEqualTo(entry.getId().toString())
                    .jsonPath("$.content[0].text")
                    .isEqualTo("Keep this answer.");
        }

        @Test
        void shouldReadStopAndDeleteAnEntryWhenAppQuestionsAreTurnedOff() {
            setUpPersonalModel();
            // A question stored before the operator turned app questions off: the intake stores it below the gate.
            Asked asked = ask(account, null, "Take this back", null);
            UUID turnId = asked.receipt().requestId();
            UUID entryId = asked.receipt().questionId();

            get(disabledClient, PATH)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.canAsk")
                    .isEqualTo(false)
                    .jsonPath("$.canDeleteConversation")
                    .isEqualTo(true)
                    .jsonPath("$.activeTurns[0].id")
                    .isEqualTo(turnId.toString());
            get(disabledClient, PATH + "/entries")
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.content[0].id")
                    .isEqualTo(entryId.toString());
            get(disabledClient, TURN, turnId)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.status")
                    .isEqualTo("QUEUED");

            stop(disabledClient, turnId, "STOPPED")
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.status")
                    .isEqualTo("STOPPED");
            disabledClient
                    .delete()
                    .uri(PATH + "/entries/{id}", entryId)
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isNoContent()
                    .expectBody(Void.class);

            notFound(get(disabledClient, TURN, turnId));
        }

        @Test
        void shouldDeleteStoredQuestionsWhenAppQuestionsAreTurnedOff() {
            setUpPersonalModel();
            // A question stored before the operator turned app questions off: the intake stores it below the gate.
            ask(account, null, "Delete my question", null);

            get(disabledClient, PATH)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.canAsk")
                    .isEqualTo(false)
                    .jsonPath("$.canDeleteConversation")
                    .isEqualTo(true);
            disabledClient
                    .delete()
                    .uri(PATH)
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isNoContent()
                    .expectBody(Void.class);
            owned(() -> assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM mentor_message WHERE account_id = ?", Integer.class, account))
                    .isZero());
        }
    }

    @Test
    void shouldReturnExactlyTheEmptyConversationWhenTheAccountHasNoPlace() {
        get(PATH).expectStatus().isOk().expectBody().json(EMPTY.formatted(0, true), JsonCompareMode.STRICT);
        get(PATH + "/entries").expectStatus().isOk().expectBody().json("{\"content\":[]}", JsonCompareMode.STRICT);
    }

    @Test
    void shouldReadOnlyPersonalEntriesInSequenceWithTheQuestionPageAndAnswerUse() {
        setUpPersonalModel();
        Asked first = ask(account, null, "First", "My goals");
        Asked second = ask(account, null, "Second", null);
        get(PATH)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.activeTurns[0].id")
                .isEqualTo(first.receipt().requestId().toString())
                .jsonPath("$.activeTurns[1].id")
                .isEqualTo(second.receipt().requestId().toString());
        UUID answer = answer(first);
        // Sequence, rather than timestamps, determines the order.
        owned(() ->
                jdbc.update("UPDATE mentor_message SET created_at = now() - interval '1 day' WHERE id = ?", answer));
        var workspace = createWorkspace("mentor-read", "Mentor", "mentor-read", AccountType.ORG, persistUser("mentor"));
        ensureMembership(workspace, developer, WorkspaceRole.MEMBER);
        var _ = ask(account, workspace.getId(), "Workspace question", null);

        get(PATH)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.id")
                .isEqualTo(first.receipt().placeId().toString())
                .jsonPath("$.latestSeq")
                .isEqualTo(3)
                .jsonPath("$.activeTurns.length()")
                .isEqualTo(1)
                .jsonPath("$.activeTurns[0].id")
                .isEqualTo(second.receipt().requestId().toString())
                .jsonPath("$.lastReadAt")
                .doesNotHaveJsonPath()
                .jsonPath("$.lastAnswerAt")
                .isNotEmpty();

        get(PATH + "/entries?size=2")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.nextCursor")
                .isEqualTo("2")
                .jsonPath("$.content.length()")
                .isEqualTo(2)
                .jsonPath("$.content[0].seq")
                .isEqualTo(2)
                .jsonPath("$.content[0].id")
                .isEqualTo(second.receipt().questionId().toString())
                .jsonPath("$.content[1].seq")
                .isEqualTo(3)
                .jsonPath("$.content[1].kind")
                .isEqualTo("ANSWER")
                .jsonPath("$.content[1].text")
                .isEqualTo("An answer")
                .jsonPath("$.content[1].turnId")
                .isEqualTo(first.receipt().requestId().toString())
                .jsonPath("$.content[1].createdAt")
                .isNotEmpty()
                .jsonPath("$.content[1].pageContext")
                .doesNotHaveJsonPath()
                .jsonPath("$.content[1].deleted")
                .isEqualTo(false)
                .jsonPath("$.content[1].vote")
                .doesNotHaveJsonPath()
                .jsonPath("$.content[1].thread")
                .doesNotHaveJsonPath()
                .jsonPath("$.content[1].links")
                .isArray()
                .jsonPath("$.content[1].links")
                .isEmpty()
                .jsonPath("$.content[1].used.anchors")
                .isArray()
                .jsonPath("$.content[1].used.anchors")
                .isEmpty()
                .jsonPath("$.content[1].used.refs")
                .isArray()
                .jsonPath("$.content[1].used.refs")
                .isEmpty()
                .jsonPath("$.content[1].used.recorded")
                .isEqualTo(false)
                .jsonPath("$.content[1].used.askedFromPage")
                .isEqualTo(true);

        get(PATH + "/entries?cursor=2&size=2")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.nextCursor")
                .doesNotHaveJsonPath()
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].id")
                .isEqualTo(first.receipt().questionId().toString())
                .jsonPath("$.content[0].kind")
                .isEqualTo("USER")
                .jsonPath("$.content[0].seq")
                .isEqualTo(1)
                .jsonPath("$.content[0].requestId")
                .isEqualTo(first.event().toString())
                .jsonPath("$.content[0].turnStatus")
                .isEqualTo("DONE")
                .jsonPath("$.content[0].pageContext")
                .isEqualTo("My goals");
    }

    @ParameterizedTest
    @CsvSource({
        "OPEN, , 0, QUEUED, ",
        "RUNNING, LIVE, 1, RUNNING, ",
        "RUNNING, LAPSED, 1, QUEUED, ",
        "ANSWERED, , 1, DONE, ",
        "STOPPED, STOPPED, 0, STOPPED, ",
        "EXPIRED, DEADLINE_PASSED, 0, FAILED, START_WAIT_EXPIRED",
        "EXPIRED, DEADLINE_PASSED, 1, FAILED, UNKNOWN",
        "FAILED, TIMED_OUT, 0, FAILED, START_WAIT_EXPIRED",
        "FAILED, TIMED_OUT, 1, FAILED, UNKNOWN",
        "FAILED, ATTEMPTS_EXHAUSTED, 3, FAILED, ATTEMPTS_EXHAUSTED",
        "FAILED, NOT_ADMITTED, 1, FAILED, UNKNOWN",
        "FAILED, TEMPORARY, 1, FAILED, UNKNOWN",
    })
    void shouldReadTheStateProvedByTheRequestAndItsAttempt(
            String state, @Nullable String reason, int claims, String status, @Nullable String failure) {
        setUpPersonalModel();
        Asked asked = ask(account, null, "What should I practice?", null);
        if ("LIVE".equals(reason) || "LAPSED".equals(reason)) {
            long leaseSeconds = "LIVE".equals(reason) ? 60 : -1;
            owned(() -> jdbc.update("""
                    UPDATE mentor_attempt SET state = 'LEASED', lease_epoch = 1, lease_token = gen_random_uuid(),
                        leased_until = now() + make_interval(secs => ?), claims = ?
                    WHERE request_id = ?
                    """, leaseSeconds, claims, asked.receipt().requestId()));
            setState(asked, state, null);
        } else {
            owned(() -> jdbc.update(
                    "UPDATE mentor_attempt SET claims = ? WHERE request_id = ?",
                    claims,
                    asked.receipt().requestId()));
            if ("ANSWERED".equals(state)) answer(asked);
            else setState(asked, state, reason);
        }

        var body = get(TURN, asked.receipt().requestId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.id")
                .isEqualTo(asked.receipt().requestId().toString())
                .jsonPath("$.conversationId")
                .isEqualTo(asked.receipt().placeId().toString())
                .jsonPath("$.requestId")
                .isEqualTo(asked.event().toString())
                .jsonPath("$.status")
                .isEqualTo(status)
                .jsonPath("$.attempt")
                .isEqualTo(claims)
                .jsonPath("$.maxAttempts")
                .isEqualTo(3)
                .jsonPath("$.partial")
                .doesNotHaveJsonPath();
        if ("RUNNING".equals(status)) body.jsonPath("$.phase").isEqualTo("STARTING");
        else body.jsonPath("$.phase").doesNotHaveJsonPath();
        if (failure == null) {
            body.jsonPath("$.failureReason")
                    .doesNotHaveJsonPath()
                    .jsonPath("$.error")
                    .doesNotHaveJsonPath();
        } else {
            body.jsonPath("$.failureReason")
                    .isEqualTo(failure)
                    .jsonPath("$.error")
                    .isNotEmpty();
        }
    }

    @Test
    void shouldPageAcrossPersonalAndPurgedWorkspacePlacesWithoutRepeatingOrSkippingEntries() {
        setUpPersonalModel();
        var firstWorkspace = createWorkspace("mentor-first", "First", "mentor-first", AccountType.ORG, developer);
        var secondWorkspace = createWorkspace("mentor-second", "Second", "mentor-second", AccountType.ORG, developer);
        var live = createWorkspace("mentor-live", "Live", "mentor-live", AccountType.ORG, developer);
        Asked first = ask(account, null, "Oldest personal question", null);
        Asked keptFirst = ask(account, firstWorkspace.getId(), "First workspace question", null);
        var _ = ask(account, live.getId(), "Live workspace question", null);
        Asked middle = ask(account, null, "Another personal question", null);
        Asked keptSecond = ask(account, secondWorkspace.getId(), "Second workspace question", null);
        Asked latest = ask(account, null, "Newest personal question", null);
        lifecycle.purgeWorkspace(firstWorkspace.getWorkspaceSlug());
        lifecycle.purgeWorkspace(secondWorkspace.getWorkspaceSlug());

        var newest = entryPage(null);
        assertThat(newest.content())
                .extracting(ConversationEntryDTO::id)
                .containsExactly(
                        keptSecond.receipt().questionId(), latest.receipt().questionId());
        assertThat(newest.nextCursor()).isEqualTo("5");

        var older = entryPage(newest.nextCursor());
        assertThat(older.content())
                .extracting(ConversationEntryDTO::id)
                .containsExactly(
                        keptFirst.receipt().questionId(), middle.receipt().questionId());
        assertThat(older.nextCursor()).isEqualTo("2");

        var oldest = entryPage(older.nextCursor());
        assertThat(oldest.content())
                .extracting(ConversationEntryDTO::id)
                .containsExactly(first.receipt().questionId());
        assertThat(oldest.nextCursor()).isNull();
    }

    @Test
    void shouldClearKeptPlacesWithThePersonalPlaceAndLeaveLiveWorkspaceHistory() {
        setUpPersonalModel();
        var purged = createWorkspace("mentor-purge", "Mentor", "mentor-purge", AccountType.ORG, developer);
        var live = createWorkspace("mentor-live", "Live", "mentor-live", AccountType.ORG, developer);
        Asked kept = ask(account, purged.getId(), "Kept question", null);
        Asked hidden = ask(account, live.getId(), "Live workspace question", null);
        var _ = ask(account, null, "Personal question", null);
        lifecycle.purgeWorkspace(purged.getWorkspaceSlug());

        delete(PATH).expectStatus().isNoContent();

        get(PATH).expectStatus().isOk().expectBody().json(EMPTY.formatted(1, true), JsonCompareMode.STRICT);
        notFound(get(TURN, kept.receipt().requestId()));
        owned(() -> assertThat(jdbc.queryForObject(
                        "SELECT text FROM mentor_message WHERE id = ?",
                        String.class,
                        hidden.receipt().questionId()))
                .isEqualTo("Live workspace question"));
    }

    @Test
    void shouldReturnTheSameNotFoundForUnknownForeignAndWorkspaceTurns() {
        setUpPersonalModel();
        var other = persistUser("mentor");
        long otherAccount = accountId(other);
        Asked foreign = ask(otherAccount, null, "Private question", null);
        var workspace = createWorkspace("mentor-other", "Mentor", "mentor-other", AccountType.ORG, other);
        ensureMembership(workspace, developer, WorkspaceRole.MEMBER);
        Asked mounted = ask(account, workspace.getId(), "Workspace question", null);
        UUID missingId = UUID.randomUUID();

        ProblemDetail missingRead = notFound(get(TURN, missingId));
        ProblemDetail missingStop = notFound(stop(missingId, "STOPPED"));
        for (var turn :
                new UUID[] {foreign.receipt().requestId(), mounted.receipt().requestId()}) {
            assertThat(notFound(get(TURN, turn)))
                    .usingRecursiveComparison()
                    .ignoringFields("instance", "properties.requestId")
                    .isEqualTo(missingRead);
            assertThat(notFound(stop(turn, "STOPPED")))
                    .usingRecursiveComparison()
                    .ignoringFields("instance", "properties.requestId")
                    .isEqualTo(missingStop);
        }
    }

    @Test
    void shouldStopAQueuedTurnAndKeepTheQuestion() {
        setUpPersonalModel();
        Asked asked = ask(account, null, "Please wait", null);
        stop(asked.receipt().requestId(), "STOPPED")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("STOPPED")
                .jsonPath("$.finishedAt")
                .isNotEmpty();
        get(TURN, asked.receipt().requestId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("STOPPED");
        get(PATH + "/entries")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(asked.receipt().questionId().toString())
                .jsonPath("$.content[0].text")
                .isEqualTo("Please wait");
    }

    @Test
    void shouldReturnAnEndedTurnAndKeepItsAnswerWhenAskedToStop() {
        setUpPersonalModel();
        Asked asked = ask(account, null, "A question", null);
        UUID answer = answer(asked);
        stop(asked.receipt().requestId(), "STOPPED")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("DONE");
        owned(() -> assertThat(jdbc.queryForObject(
                        "SELECT delivery_generation FROM mentor_request WHERE id = ?",
                        Long.class,
                        asked.receipt().requestId()))
                .isZero());
        get(PATH + "/entries")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[1].id")
                .isEqualTo(answer.toString());
    }

    @Test
    void shouldRejectAStatusOtherThanStopped() {
        stop(UUID.randomUUID(), "DONE").expectStatus().isBadRequest().expectBody(Void.class);
    }

    @Test
    void shouldReturnTheBusyProblemWithRetryAfterWhenAWriterHoldsTheAccountGuard() {
        setUpPersonalModel();
        Asked asked = ask(account, null, "A question", null);
        owned(() -> {
            jdbc.queryForObject("SELECT id FROM account WHERE id = ? FOR UPDATE", Long.class, account);
            assertBusy(get(PATH));
            assertBusy(get(PATH + "/entries"));
            assertBusy(get(TURN, asked.receipt().requestId()));
            assertBusy(stop(asked.receipt().requestId(), "STOPPED"));
        });
        get(TURN, asked.receipt().requestId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("QUEUED");
    }

    @Test
    void shouldReturnTheSameNotFoundForAStreamWhenPersonalAuthorityIsRefused() {
        setUpPersonalModel();
        var _ = ask(account, null, "Private question", null);
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", account);

        ProblemDetail refusedRead = notFound(get(PATH));
        assertThat(notFound(streamRequest().exchange()))
                .usingRecursiveComparison()
                .ignoringFields("instance", "properties.requestId")
                .isEqualTo(refusedRead);
    }

    @Test
    void shouldReturnTheBusyProblemInsteadOfOpeningAStreamWhenAWriterHoldsTheAccountGuard() {
        owned(() -> {
            jdbc.queryForObject("SELECT id FROM account WHERE id = ? FOR UPDATE", Long.class, account);
            assertBusy(streamRequest().exchange());
        });
    }

    @Test
    void shouldStartEveryStreamWithAFreshSnapshot() {
        var empty = firstEvent();
        assertThat(empty.event()).isEqualTo("snapshot");
        assertThat(empty.data())
                .contains("\"latestSeq\":0", "\"canAsk\":true", "\"canDeleteConversation\":true")
                .doesNotContain("\"id\"");
        setUpPersonalModel();
        Asked asked = ask(account, null, "A question", null);
        var populated = firstEvent();
        assertThat(populated.event()).isEqualTo("snapshot");
        assertThat(populated.data())
                .contains(asked.receipt().placeId().toString(), "\"latestSeq\":1")
                .doesNotContain("lastReadAt");
    }

    @Test
    void shouldSendTheStoredQuestionAndThenTheStoppedTurnOnTheOpenStream() throws InterruptedException {
        setUpPersonalModel();
        ConversationLedgerProbe.on(notifications).awaitListening(transactions, legacyTurns, Duration.ofSeconds(10));
        var events = new LinkedBlockingQueue<ServerSentEvent<String>>();
        var subscription = stream().filter(event -> event.event() != null).subscribe(events::add);
        try {
            var snapshot = events.poll(5, TimeUnit.SECONDS);
            assertNotNull(snapshot);
            assertThat(snapshot.event()).isEqualTo("snapshot");
            var question = ask(account, null, "A question streamed after commit", "My goals");
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(events).anySatisfy(event -> {
                        assertThat(event.event()).isEqualTo("entry");
                        assertThat(event.data())
                                .contains(question.receipt().questionId().toString(), "My goals");
                    }));
            stop(question.receipt().requestId(), "STOPPED")
                    .expectStatus()
                    .isOk()
                    .expectBody(Void.class);
            await().atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(events).anySatisfy(event -> {
                        assertThat(event.event()).isEqualTo("turn");
                        assertThat(event.data())
                                .contains(question.receipt().requestId().toString(), "STOPPED");
                    }));
        } finally {
            subscription.dispose();
        }
    }

    @Test
    void shouldNameTheScopeEpochOnEveryReadAndTheRaisedOneAfterADelete() {
        setUpPersonalModel();
        Asked deleted = ask(account, null, "Take this back", null);
        Asked kept = ask(account, null, "Keep this one", null);
        UUID keptTurn = kept.receipt().requestId();

        assertScopeEpoch(get(PATH), "0");
        assertScopeEpoch(get(PATH + "/entries"), "0");
        assertScopeEpoch(get(TURN, keptTurn), "0");

        delete(PATH + "/entries/{id}", deleted.receipt().questionId())
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertScopeEpoch(get(PATH), "1");
        assertScopeEpoch(get(PATH + "/entries"), "1");
        assertScopeEpoch(get(TURN, keptTurn), "1");
    }

    @Test
    void shouldStartAnotherDevicesOpenStreamOverAtTheRaisedEpochWhenADeleteRemovesFromTheConversation()
            throws InterruptedException {
        setUpPersonalModel();
        Asked asked = ask(account, null, "Take this back", null);
        var _ = ask(account, null, "Keep this one", null);
        ConversationLedgerProbe.on(notifications).awaitListening(transactions, legacyTurns, Duration.ofSeconds(10));
        var snapshots = new LinkedBlockingQueue<ServerSentEvent<String>>();
        var otherDevice =
                stream().filter(event -> "snapshot".equals(event.event())).subscribe(snapshots::add);
        try {
            var opened = snapshots.poll(5, TimeUnit.SECONDS);
            assertNotNull(opened);
            assertThat(opened.data())
                    .contains("\"scopeEpoch\":0", asked.receipt().requestId().toString());

            delete(PATH + "/entries/{id}", asked.receipt().questionId())
                    .expectStatus()
                    .isNoContent()
                    .expectHeader()
                    .valueEquals(ConversationController.SCOPE_EPOCH_HEADER, "1")
                    .expectBody(Void.class);

            var restarted = snapshots.poll(5, TimeUnit.SECONDS);
            assertNotNull(restarted);
            assertThat(restarted.data())
                    .contains("\"scopeEpoch\":1")
                    .doesNotContain(asked.receipt().requestId().toString());
            assertThat(firstEvent().data()).as("a reconnect").contains("\"scopeEpoch\":1");
            get(PATH)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.scopeEpoch")
                    .isEqualTo(1);

            delete(PATH).expectStatus().isNoContent().expectBody(Void.class);

            var cleared = snapshots.poll(5, TimeUnit.SECONDS);
            assertNotNull(cleared);
            assertThat(cleared.data()).contains("\"scopeEpoch\":2");
        } finally {
            otherDevice.dispose();
        }
    }

    @Test
    void shouldStoreTheQuestionAndAnswer202WithItsRequestAndTheSameBodyOnARetry() {
        setUpPersonalModel();
        ready(account);
        UUID event = UUID.randomUUID();
        Map<String, Object> body = Map.of("requestId", event, "text", "How do I start?", "pageContext", "Goals");

        get(PATH).expectStatus().isOk().expectBody().json(EMPTY.formatted(0, true), JsonCompareMode.STRICT);
        var first = submit(body)
                .expectStatus()
                .isAccepted()
                .expectBody()
                .jsonPath("$.turn.requestId")
                .isEqualTo(event.toString())
                .jsonPath("$.turn.status")
                .isEqualTo("QUEUED")
                .jsonPath("$.question.text")
                .isEqualTo("How do I start?")
                .jsonPath("$.question.pageContext")
                .isEqualTo("Goals")
                .returnResult()
                .getResponseBody();
        var again = submit(body)
                .expectStatus()
                .isAccepted()
                .expectBody()
                .returnResult()
                .getResponseBody();

        assertThat(again).as("a retry returns the first submission").isEqualTo(first);
        owned(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM mentor_request WHERE account_id = ?", Integer.class, account))
                .isOne());
    }

    @Test
    void shouldRefuseAnAnchorAThreadAndAReusedRequestIdAndStoreNothingForThem() {
        setUpPersonalModel();
        ready(account);
        rejected(
                submit(Map.of(
                        "requestId", UUID.randomUUID(),
                        "text", "With evidence",
                        "anchors",
                                List.of(Map.of(
                                        "kind",
                                        "WORK_ITEM",
                                        "id",
                                        "1",
                                        "revision",
                                        "1",
                                        "teamId",
                                        UUID.randomUUID())))),
                "conversation.rejected.anchor-unavailable");
        rejected(
                submit(Map.of(
                        "requestId", UUID.randomUUID(), "text", "In a thread", "parentEntryId", UUID.randomUUID())),
                "conversation.rejected.not-a-thread-parent");
        owned(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM mentor_source WHERE account_id = ?", Integer.class, account))
                .isZero());

        UUID event = UUID.randomUUID();
        submit(Map.of("requestId", event, "text", "First words")).expectStatus().isAccepted();
        rejected(submit(Map.of("requestId", event, "text", "Other words")), "conversation.rejected.request-id-reused");
    }

    @Test
    void shouldRefuseWithTheReadinessCodeOfThePersonalConversation() {
        jdbc.update("UPDATE account SET status = 'ACTIVE', ai_choice = NULL WHERE id = ?", account);
        refused(
                submit(Map.of("requestId", UUID.randomUUID(), "text", "Hello")),
                "conversation.refused.choice-required");
        jdbc.update("UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?", account);
        refused(submit(Map.of("requestId", UUID.randomUUID(), "text", "Hello")), "conversation.refused.confirm-scope");
        jdbc.update("UPDATE account SET ai_personal_scope_at = now() WHERE id = ?", account);
        refused(submit(Map.of("requestId", UUID.randomUUID(), "text", "Hello")), "conversation.refused.not-set-up");
        owned(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM mentor_source WHERE account_id = ?", Integer.class, account))
                .isZero());
    }

    @Test
    void shouldDeleteTheOwnQuestionOnceAndAnswerTheSameNotFoundAfterwards() {
        setUpPersonalModel();
        Asked asked = ask(account, null, "Take this back", null);

        delete(PATH + "/entries/{id}", asked.receipt().questionId())
                .expectStatus()
                .isNoContent()
                .expectHeader()
                .valueEquals(ConversationController.SCOPE_EPOCH_HEADER, "1");

        get(PATH + "/entries")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content")
                .isEmpty();
        notFound(delete(PATH + "/entries/{id}", asked.receipt().questionId()));
        notFound(delete(PATH + "/entries/{id}", UUID.randomUUID()));
    }

    @Test
    void shouldDeleteTheWholeConversationFenceItsOpenRequestAndChangeNothingTheSecondTime() {
        setUpPersonalModel();
        Asked first = ask(account, null, "First", null);
        Asked open = ask(account, null, "Still open", null);
        answer(first);

        delete(PATH).expectStatus().isNoContent();

        get(PATH).expectStatus().isOk().expectBody().json(EMPTY.formatted(1, true), JsonCompareMode.STRICT);
        owned(() -> {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM mentor_place WHERE account_id = ?", Integer.class, account))
                    .isZero();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM mentor_message WHERE account_id = ?", Integer.class, account))
                    .isZero();
            assertThat(jdbc.queryForMap(
                            "SELECT state, end_reason FROM mentor_request WHERE id = ?",
                            open.receipt().requestId()))
                    .as("the open request is fenced, so nothing more is sent for it")
                    .containsEntry("state", "STOPPED")
                    .containsEntry("end_reason", "SOURCE_DELETED");
        });
        delete(PATH).expectStatus().isNoContent();
    }

    @Test
    void shouldAnswerBusyForAnAskAndADeleteWhileAWriterHoldsTheAccountGuard() {
        setUpPersonalModel();
        Asked asked = ask(account, null, "A question", null);
        owned(() -> {
            jdbc.queryForObject("SELECT id FROM account WHERE id = ? FOR UPDATE", Long.class, account);
            assertBusy(submit(Map.of("requestId", UUID.randomUUID(), "text", "Another")));
            assertBusy(delete(PATH + "/entries/{id}", asked.receipt().questionId()));
            assertBusy(delete(PATH));
        });
        get(PATH + "/entries")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(1);
    }

    private ServerSentEvent<String> firstEvent() {
        var event = stream().next().block(Duration.ofSeconds(5));
        assertNotNull(event);
        return event;
    }

    private WebTestClient.RequestHeadersSpec<?> streamRequest() {
        return client.get()
                .uri(PATH + "/events")
                .headers(TestAuthUtils.withCurrentUser())
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_PROBLEM_JSON);
    }

    private Flux<ServerSentEvent<String>> stream() {
        return client.get()
                .uri(PATH + "/events")
                .headers(TestAuthUtils.withCurrentUser())
                .accept(MediaType.TEXT_EVENT_STREAM)
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(new ParameterizedTypeReference<ServerSentEvent<String>>() {})
                .getResponseBody();
    }

    private static void assertScopeEpoch(WebTestClient.ResponseSpec response, String scopeEpoch) {
        response.expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals(ConversationController.SCOPE_EPOCH_HEADER, scopeEpoch)
                .expectBody(Void.class);
    }

    private void assertBusy(WebTestClient.ResponseSpec response) {
        response.expectStatus()
                .isEqualTo(503)
                .expectHeader()
                .valueEquals(HttpHeaders.RETRY_AFTER, "2")
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.CONVERSATION_BUSY.uri().toString())
                .jsonPath("$.detail")
                .isEqualTo("Hephaestus is busy with this conversation. Try again in a moment.");
    }

    private static ProblemDetail notFound(WebTestClient.ResponseSpec response) {
        var problem = response.expectStatus()
                .isNotFound()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody();
        assertNotNull(problem);
        return problem;
    }

    private WebTestClient.ResponseSpec get(String path, Object... args) {
        return get(client, path, args);
    }

    private static WebTestClient.ResponseSpec get(WebTestClient client, String path, Object... args) {
        return client.get()
                .uri(path, args)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    private CursorPageDTO<ConversationEntryDTO> entryPage(@Nullable String cursor) {
        String path = PATH + "/entries?size=2";
        var response = cursor == null ? get(path) : get(path + "&cursor={cursor}", cursor);
        var page = response.expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<CursorPageDTO<ConversationEntryDTO>>() {})
                .returnResult()
                .getResponseBody();
        assertNotNull(page);
        return page;
    }

    private WebTestClient.ResponseSpec stop(UUID turn, String status) {
        return stop(client, turn, status);
    }

    private static WebTestClient.ResponseSpec stop(WebTestClient client, UUID turn, String status) {
        return client.patch()
                .uri(TURN + "/status", turn)
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(Map.of("status", status))
                .exchange();
    }

    private WebTestClient.ResponseSpec submit(Map<String, Object> body) {
        return submit(client, body);
    }

    private static WebTestClient.ResponseSpec submit(WebTestClient client, Map<String, Object> body) {
        return client.post()
                .uri(PATH + "/turns")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec delete(String path, Object... args) {
        return client.delete()
                .uri(path, args)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    private static void rejected(WebTestClient.ResponseSpec response, String code) {
        labelled(response, ProblemType.CONVERSATION_REJECTED, code);
    }

    private static void refused(WebTestClient.ResponseSpec response, String code) {
        labelled(response, ProblemType.CONVERSATION_REFUSED, code);
    }

    private static void labelled(WebTestClient.ResponseSpec response, ProblemType type, String code) {
        response.expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(type.uri().toString())
                .jsonPath("$.label.code")
                .isEqualTo(code);
    }

    /** The account chose cloud AI and confirmed it for its own conversation. */
    private void ready(long owner) {
        jdbc.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now(),"
                        + " ai_personal_scope_at = now() WHERE id = ?",
                owner);
    }

    private Asked ask(long owner, @Nullable Long workspace, String text, @Nullable String page) {
        jdbc.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now(),"
                        + " ai_personal_scope_at = now() WHERE id = ?",
                owner);
        UUID event = UUID.randomUUID();
        var result = questions.ask(new AppQuestions.Question(owner, workspace, event, text, null, page));
        assertThat(result).isInstanceOf(AppQuestions.Ask.Asked.class);
        return new Asked(event, (AppQuestions.Ask.Asked) result);
    }

    private void owned(Runnable operation) {
        transactions.executeWithoutResult(status -> {
            owners.ofJob(account);
            operation.run();
        });
    }

    private void setState(Asked asked, String state, @Nullable String reason) {
        owned(() -> jdbc.update("""
                UPDATE mentor_request SET state = ?, end_reason = ?,
                    settled_at = CASE WHEN ? IN ('OPEN', 'RUNNING') THEN NULL ELSE now() END
                WHERE id = ?
                """, state, reason, state, asked.receipt().requestId()));
    }

    private UUID answer(Asked asked) {
        UUID id = UUID.randomUUID();
        owned(() -> {
            jdbc.update(
                    "UPDATE mentor_place SET last_seq = last_seq + 1 WHERE id = ?",
                    asked.receipt().placeId());
            jdbc.update(
                    """
                    INSERT INTO mentor_message(id, account_id, place_id, kind, native_id, request_id, seq, text, created_at)
                    SELECT ?, account_id, id, 'ANSWER', ?, ?, last_seq, 'An answer', now()
                    FROM mentor_place WHERE id = ?
                    """,
                    id,
                    id.toString(),
                    asked.receipt().requestId(),
                    asked.receipt().placeId());
            setState(asked, "ANSWERED", null);
        });
        return id;
    }

    private void setUpPersonalModel() {
        var connection = connections.save(LlmCatalogTestFixtures.connection("mentor-reads"));
        var model = LlmCatalogTestFixtures.model(connection, "mentor-reads", "mentor-reads");
        model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.PROVIDER, null));
        model.setContextWindow(100_000);
        model.setMaxOutputTokens(4_000);
        model = models.save(model);
        var price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(PricingMode.PRICED);
        price.setPer1mInputUsd(BigDecimal.ONE);
        price.setPer1mOutputUsd(BigDecimal.ONE);
        price.setPer1mCacheReadUsd(BigDecimal.ONE);
        price.setPer1mCacheWriteUsd(BigDecimal.ONE);
        price.setEffectiveFrom(Instant.now());
        prices.save(price);
        jdbc.update("""
                INSERT INTO personal_model_assignment(tier, llm_model_id, changed_at) VALUES ('CLOUD', ?, now())
                ON CONFLICT (tier) DO UPDATE SET llm_model_id = EXCLUDED.llm_model_id, changed_at = EXCLUDED.changed_at
                """, model.getId());
        jdbc.update("""
                INSERT INTO instance_llm_settings(id, allow_workspace_connections, personal_monthly_budget_usd,
                    personal_account_monthly_budget_usd)
                VALUES (1, true, 100, 5) ON CONFLICT (id) DO UPDATE SET
                    personal_monthly_budget_usd = 100, personal_account_monthly_budget_usd = 5
                """);
    }

    private record Asked(UUID event, AppQuestions.Ask.Asked receipt) {}
}
