package de.tum.cit.aet.hephaestus.mentor.conversation.turn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunReaper;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetHold;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceJson;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationDeletions;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerEvents;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLlmConfig;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.feedback.ConversationFeedbackRows;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationClaims;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationCopyOutcome;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.ConversationReceipts;
import de.tum.cit.aet.hephaestus.testconfig.DuePublications;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.modulith.events.core.EventPublicationRegistry;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * Ending an attempt: billing it to the usage ledger when it ends and when its lease expires, and settling the
 * conversation copies it claimed by what its answer showed.
 */
class ConversationTurnCompletionIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ConversationDeletions deletions;

    @Autowired
    private TurnRunsAdapter runs;

    @Autowired
    private LlmUsageEventRepository usage;

    @Autowired
    private LlmBudgetService budget;

    @Autowired
    private AgentRunReaper reaper;

    @Autowired
    private ConversationTurnClaims claims;

    /** $10 per million input tokens; nothing else is priced. */
    private static final ConversationLlmConfig ADMITTED = LlmCatalogTestFixtures.admittedConversationConfig();

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnRepository turnRepository;

    @Autowired
    private ConversationTurnCompletion completion;

    @Autowired
    private ConversationTimeline timeline;

    @Autowired
    private LlmUsageRecorder recorder;

    @Autowired
    private MeterRegistry metrics;

    @Autowired
    private JdbcTemplate jdbc;

    /** A fixture changes the schema as its owner: the application role cannot. */
    private final JdbcTemplate schemaOwner = PostgreSQLTestContainer.ownerJdbc();

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ConversationClaims feedback;

    @Autowired
    private FailedEventPublications failedPublications;

    @Autowired
    private EventPublicationRegistry publicationRegistry;

    private Workspace workspace;
    private long account;
    private Conversation main;

    @BeforeEach
    void setUpLedger() {
        User developer = persistUser("ask-billing-developer");
        workspace = createWorkspace("ask-billing", "Hephaestus", "ask-org", AccountType.ORG, developer);
        account = accountId(developer);
        main = conversations.findOrCreateMain(workspace.getId(), account);
    }

    @ParameterizedTest
    @CsvSource({"DONE,COMPLETED", "FAILED,FAILED", "STOPPED,CANCELLED"})
    void shouldEndTheRunWithItsTurnsOutcome(ConversationTurn.Status outcome, String reason) {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        if (outcome == ConversationTurn.Status.STOPPED) turns.stop(workspace.getId(), turn.getId());
        end(turn, outcome, List.of());
        assertThat(turnRepository.findById(turn.getId()).orElseThrow().getStatus())
                .isEqualTo(outcome);
        assertThat(jdbc.queryForObject(
                        "SELECT stop_reason FROM agent_run WHERE id=? AND workspace_id=?",
                        String.class,
                        turn.getRunId(),
                        turn.getWorkspaceId()))
                .isEqualTo(reason);
    }

    /** Feedback the attempt claimed through {@code show_feedback}. */
    private UUID claimed(ConversationTurn turn) {
        return ConversationFeedbackRows.claimedBy(jdbc, workspace.getId(), account, turn.getId(), "Pin images.");
    }

    /** Hephaestus's message that shows the feedback, the call's successful result, and its closing words. */
    private static List<JsonNode> showing(UUID feedbackId, String messageId) {
        return List.of(
                ConversationLedgerFixtures.showFeedback(
                        messageId, "Here is what I saw.", Map.of("call-1", feedbackId), "Pin."),
                ConversationLedgerFixtures.toolResult(
                        ConversationLedgerFixtures.piId(), "call-1", "show_feedback", "Shown", false),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Anything else?"));
    }

    private void end(ConversationTurn turn, ConversationTurn.Status outcome, List<JsonNode> entries) {
        completion.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnCompletion.Ending(
                        outcome, entries, outcome == ConversationTurn.Status.FAILED ? "x" : null, null, null, null));
    }

    /** The feedback's state, its copy's state, whether a receipt settled the copy, and the answer it names. */
    private String settled(UUID feedbackId) {
        ConversationReceipts.awaitSettled(jdbc);
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT f.state||'/'||c.chat_state||'/'||(c.chat_posted_at IS NOT NULL OR c.chat_last_error IS NOT NULL)||'/'"
                        + "||COALESCE((SELECT e.payload->>'id' FROM conversation_entry e WHERE e.id=c.conversation_entry_id),'-')"
                        + " FROM feedback f JOIN feedback_copy c ON c.feedback_id=f.id WHERE f.id=?",
                String.class,
                feedbackId));
    }

    /**
     * The database refuses the receipt of this feedback, as a database that is briefly away does, until
     * {@link #databaseBack} ends the outage.
     */
    private void databaseAway(UUID feedbackId) {
        schemaOwner.execute("CREATE TABLE IF NOT EXISTS test_receipt_outage(feedback_id uuid PRIMARY KEY)");
        schemaOwner.execute("""
                CREATE OR REPLACE FUNCTION test_receipt_outage() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                 IF EXISTS(SELECT 1 FROM test_receipt_outage WHERE feedback_id=NEW.feedback_id) THEN
                  RAISE EXCEPTION 'database away' USING ERRCODE='08006';
                 END IF;
                 RETURN NEW;
                END $$""");
        schemaOwner.execute("CREATE OR REPLACE TRIGGER test_receipt_outage BEFORE UPDATE ON feedback_copy"
                + " FOR EACH ROW EXECUTE FUNCTION test_receipt_outage()");
        jdbc.update("INSERT INTO test_receipt_outage(feedback_id) VALUES (?)", feedbackId);
    }

    private void databaseBack(UUID feedbackId) {
        jdbc.update("DELETE FROM test_receipt_outage WHERE feedback_id=?", feedbackId);
    }

    /** The outage is schema; schema left behind leaks into every later class that reads the catalog. */
    @AfterEach
    void removeOutage() {
        schemaOwner.execute("DROP TRIGGER IF EXISTS test_receipt_outage ON feedback_copy");
        schemaOwner.execute("DROP FUNCTION IF EXISTS test_receipt_outage()");
        schemaOwner.execute("DROP TABLE IF EXISTS test_receipt_outage");
    }

    @Test
    void shouldRegisterTheTurnTimersAtStartWithTheObjectivesBuckets() {
        assertThat(Arrays.stream(metrics.get(AgentMetrics.AGENT_RUN_FIRST_TOKEN)
                                .tags("kind", "turn", "start", "cold")
                                .timer()
                                .takeSnapshot()
                                .histogramCounts())
                        .map(bucket -> bucket.bucket(TimeUnit.SECONDS)))
                .containsExactly(0.5, 1.0, 2.0, 5.0, 10.0, 20.0, 30.0, 60.0);
        assertThat(Arrays.stream(metrics.get(AgentMetrics.CONVERSATION_TURN_DURATION)
                                .timer()
                                .takeSnapshot()
                                .histogramCounts())
                        .map(bucket -> bucket.bucket(TimeUnit.SECONDS)))
                .containsExactly(1.0, 2.0, 5.0, 10.0, 20.0, 30.0, 60.0, 120.0, 300.0, 600.0);
    }

    @Test
    void shouldSettleTheReceiptWhenItsFailedPublicationIsResubmittedAfterATransientFailure() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        UUID shown = claimed(turn);
        databaseAway(shown);

        end(turn, ConversationTurn.Status.DONE, showing(shown, "m7a1b2c3"));

        assertThat(settled(shown)).as("the receipt failed").isEqualTo("UNCONFIRMED/WRITE_STARTED/false/-");
        assertThat(ConversationReceipts.failed(jdbc)).isPositive();
        databaseBack(shown);

        DuePublications.age(jdbc, ConversationReceiptsDue.class);
        failedPublications.resubmit(ResubmissionOptions.defaults().withMinAge(Duration.ZERO));

        assertThat(settled(shown)).isEqualTo("DELIVERED/POSTED/true/m7a1b2c3");
    }

    @Test
    void shouldSettleTheReceiptAfterARestartWhenTheProcessDiedAfterTheOutcomeCommitted() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        UUID shown = claimed(turn);
        // The process dies after the end committed and before the receipt was stored.
        databaseAway(shown);
        end(turn, ConversationTurn.Status.DONE, showing(shown, "m8a1b2c3"));
        assertThat(settled(shown)).isEqualTo("UNCONFIRMED/WRITE_STARTED/false/-");
        databaseBack(shown);

        // A process that dies leaves its publication in processing. The staleness check marks it failed, and
        // redelivery takes it.
        jdbc.update(
                "UPDATE event_publication SET status = 'PROCESSING' WHERE event_type = ?",
                ConversationReceiptsDue.class.getName());
        DuePublications.age(jdbc, ConversationReceiptsDue.class);
        publicationRegistry.markStalePublicationsFailed(status -> Duration.ofMinutes(15));
        failedPublications.resubmit(ResubmissionOptions.defaults().withMinAge(Duration.ZERO));

        assertThat(settled(shown)).isEqualTo("DELIVERED/POSTED/true/m8a1b2c3");
    }

    @Test
    void shouldLogAnEndedTurnOnceAndARolledBackEndNever() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        UUID shown = claimed(turn);

        try (var logs = new LogCapture(ConversationTurnCompletion.class)) {
            transactionTemplate.executeWithoutResult(status -> {
                end(turn, ConversationTurn.Status.DONE, showing(shown, "m6a1b2c3"));
                status.setRollbackOnly();
            });
            assertThat(logs.events("conversation.turn.ended")).isEmpty();

            end(turn, ConversationTurn.Status.DONE, showing(shown, "m6a1b2c3"));

            assertThat(logs.events("conversation.turn.ended")).singleElement().satisfies(fields -> {
                assertThat(fields).containsEntry("turn.id", turn.getId().toString());
                assertThat(fields).containsEntry("turn.outcome", "done");
            });
        }
    }

    @Test
    void shouldMakeNoReceiptDueWhenTheEndRollsBack() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        UUID shown = claimed(turn);

        transactionTemplate.executeWithoutResult(status -> {
            end(turn, ConversationTurn.Status.DONE, showing(shown, "m9a1b2c3"));
            status.setRollbackOnly();
        });

        assertThat(settled(shown)).isEqualTo("UNCONFIRMED/WRITE_STARTED/false/-");
        assertThat(turnRepository.findById(turn.getId()).orElseThrow().getStatus())
                .isEqualTo(ConversationTurn.Status.RUNNING);
    }

    @Test
    void shouldSettleTheClaimsOfAnAttemptTheLedgerTookBackUnconfirmed() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        UUID called = claimed(turn);
        ConversationTurn running = turnRepository.findById(turn.getId()).orElseThrow();
        ConversationTurnService.LostAttempt lost = transactionTemplate.execute(
                status -> turns.requeueRunning(workspace.getId(), running.getConversationId())
                        .orElseThrow());

        assertThat(Objects.requireNonNull(lost).attempt()).isEqualTo(running.getAttempt());
        assertThat(settled(called))
                .as("its host may have shown the words, so they are never shown again")
                .isEqualTo("UNCONFIRMED/WRITE_STARTED/true/-");
    }

    @Test
    void shouldDeliverTheFeedbackOnTheMessageThatShowedItWhenAnAppAnswerEndsDone() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        UUID shown = claimed(turn);
        UUID notShown = claimed(turn);

        end(turn, ConversationTurn.Status.DONE, showing(shown, "m0a1b2c3"));

        assertThat(settled(shown)).isEqualTo("DELIVERED/POSTED/true/m0a1b2c3");
        assertThat(settled(notShown)).as("the answer never showed it").isEqualTo("FAILED/FAILED/true/-");
    }

    @Test
    void shouldLeaveTheFeedbackUnconfirmedWhenTheAttemptFailsAfterItsCallAndFailWhatItNeverShowed() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        UUID called = claimed(turn);
        UUID neverCalled = claimed(turn);

        end(turn, ConversationTurn.Status.FAILED, showing(called, "m1a1b2c3"));

        assertThat(settled(called)).isEqualTo("UNCONFIRMED/WRITE_STARTED/true/-");
        assertThat(settled(neverCalled)).isEqualTo("FAILED/FAILED/true/-");
    }

    /**
     * #5238: an erasure step that completes during the attempt no longer decides the attempt's end. The step holds the
     * context fence of the workspaces it selects and revokes their sandboxes, so an attempt there cannot end
     * ({@code TurnSandboxRunKindIntegrationTest}). An end that arrives comes from a workspace the step did not fence: the
     * turn ends done, and the feedback it showed is delivered. An erasure receipt alone never fails a turn.
     */
    @Test
    void shouldDeliverTheFeedbackOfATurnThatEndsWhileAnErasureOfAnotherWorkspaceCompletes() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        UUID called = claimed(turn);
        UUID erasure = UUID.randomUUID();
        schemaOwner.update("""
                INSERT INTO person_data_request(id,state,counts_json,completed_json,created_at,expires_at,version)
                VALUES (?,'ERASING','{}',CAST(jsonb_build_object(?::text,jsonb_build_object('completedAt',clock_timestamp()))
                    AS text),now(),now() + interval '2 days',0)
                """, erasure, ConversationEntryRepository.COPIES_PERSON_DATA_STORE);
        try {
            end(turn, ConversationTurn.Status.DONE, showing(called, "m4a1b2c3"));

            assertThat(turnRepository.findById(turn.getId()).orElseThrow().getStatus())
                    .isEqualTo(ConversationTurn.Status.DONE);
            assertThat(settled(called)).isEqualTo("DELIVERED/POSTED/true/m4a1b2c3");
        } finally {
            schemaOwner.update("DELETE FROM person_data_request WHERE id = ?", erasure);
        }
    }

    @Test
    void shouldLeaveTheFeedbackUnconfirmedWhenTheDeveloperStopsTheAnswerThatShowedIt() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        UUID called = claimed(turn);
        turns.stop(workspace.getId(), turn.getId());

        end(turn, ConversationTurn.Status.STOPPED, showing(called, "m2a1b2c3"));

        assertThat(settled(called)).isEqualTo("UNCONFIRMED/WRITE_STARTED/true/-");
    }

    /**
     * A tool call holds the turn, as a claim's does, while the end waits for the turn. A claim stamped after the end
     * started commits before the tool call lets the turn go. The end reads its cutoff after it takes the turn, so the
     * cutoff follows every claim that committed while it waited: a cutoff read before the lock, or the transaction's
     * start, precedes this claim.
     */
    @Test
    void shouldSettleAClaimThatCommittedWhileTheEndWaitedForTheTurn() throws Exception {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        UUID called = UUID.randomUUID();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        var toolCall = CompletableFuture.runAsync(() -> transactionTemplate.executeWithoutResult(status -> {
            jdbc.queryForList("SELECT id FROM conversation_turn WHERE id = ? FOR SHARE", turn.getId());
            held.countDown();
            try {
                assertThat(release.await(30, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }));
        assertThat(held.await(30, TimeUnit.SECONDS)).isTrue();
        var ending =
                CompletableFuture.runAsync(() -> end(turn, ConversationTurn.Status.DONE, showing(called, "m5a1b2c3")));
        try {
            awaitALockWaitForTheTurn();
            ConversationFeedbackRows.claimedBy(jdbc, workspace.getId(), account, turn.getId(), "Pin images.", called);
        } finally {
            release.countDown();
        }
        toolCall.get(30, TimeUnit.SECONDS);
        ending.get(30, TimeUnit.SECONDS);

        assertThat(settled(called)).isEqualTo("DELIVERED/POSTED/true/m5a1b2c3");
    }

    private void awaitALockWaitForTheTurn() throws InterruptedException {
        for (int i = 0; i < 300; i++) {
            Integer waiting = jdbc.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()"
                            + " AND wait_event_type = 'Lock' AND query LIKE '%conversation_turn%'",
                    Integer.class);
            if (waiting != null && waiting > 0) return;
            Thread.sleep(50); // NOPMD - poll interval of a bounded wait
        }
        throw new AssertionError("The end never waited for the turn");
    }

    @Test
    void shouldSettleALostAttemptsClaimUnconfirmedSoItsRetryCannotClaimItAgain() {
        ConversationTurn first = admittedTurn(Duration.ofSeconds(-1));
        UUID called = claimed(first);

        reaper.reap();

        assertThat(settled(called)).isEqualTo("UNCONFIRMED/WRITE_STARTED/true/-");
        ConversationTurn second = claims.claimNext().orElseThrow();
        assertThat(second.getAttempt()).isEqualTo(2);
        assertThat(feedback.claimConversationCopy(
                        workspace.getId(), account, called, second.getId(), second.getAttempt()))
                .isEmpty();
        end(second, ConversationTurn.Status.DONE, showing(called, "m3a1b2c3"));
        assertThat(settled(called))
                .as("the retry's end settles none of the lost attempt's claims")
                .isEqualTo("UNCONFIRMED/WRITE_STARTED/true/-");
    }

    @Test
    void shouldShowEachAttemptStartingUntilTheProxyAdmitsItsFirstModelCallAndNameTheExhaustedAttempts() {
        ConversationTurn first = admittedTurn(Duration.ofMinutes(5));
        assertThat(read(first).phase()).isEqualTo(ConversationTurn.Phase.STARTING);
        assertThat(read(first).maxAttempts()).isEqualTo(ConversationTurn.MAX_ATTEMPTS);

        proxyCall(first, 100);
        assertThat(read(first).phase()).isEqualTo(ConversationTurn.Phase.WORKING);

        expire(first);
        reaper.reap();
        ConversationTurn second = claims.claimNext().orElseThrow();
        assertThat(second.getAttempt()).isEqualTo(2);
        assertThat(read(second).phase())
                .as("the lost attempt's call does not count for its retry")
                .isEqualTo(ConversationTurn.Phase.STARTING);
        proxyCall(second, 100);
        assertThat(read(second).phase()).isEqualTo(ConversationTurn.Phase.WORKING);

        expire(second);
        reaper.reap();
        ConversationTurnDTO failed = read(second);
        assertThat(failed.status()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(failed.phase()).isNull();
        assertThat(failed.failureReason()).isEqualTo(ConversationTurn.FailureReason.ATTEMPTS_EXHAUSTED);
    }

    private ConversationTurnDTO read(ConversationTurn turn) {
        return timeline.turn(workspace.getId(), account, turn.getId());
    }

    /** A claimed attempt admitted at {@link #ADMITTED}'s rates. */
    private ConversationTurn admittedTurn(Duration lease) {
        submit(main);
        ConversationTurn turn = claims.claimNext().orElseThrow();
        admit(turn);
        if (lease.isNegative()) expire(turn);
        return turn;
    }

    private ConversationTurnService.Submission submit(Conversation conversation) {
        return turns.submit(
                workspace.getId(),
                conversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        "Question",
                        UUID.randomUUID().toString(),
                        null,
                        null));
    }

    private void expire(ConversationTurn turn) {
        claims.expireLease(turn);
    }

    /** Admits the attempt as the worker does. */
    private void admit(ConversationTurn turn) {
        transactionTemplate.executeWithoutResult(tx -> turns.admit(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                ConversationTurnStarter.admission(ADMITTED).toJson()));
    }

    /** One proxied call of the attempt at its admitted rates, opened and measured as the proxy does. */
    private void proxyCall(ConversationTurn turn, long input) {
        transactionTemplate.executeWithoutResult(tx -> {
            UUID call = openCall(turn, null);
            recorder.complete(call, turn.getWorkspaceId(), new LlmUsageRecorder.CallUsage(input, 10, 0, 0, 0, 0));
        });
    }

    private UUID openCall(ConversationTurn turn, @Nullable BigDecimal bound) {
        return recorder.open(new LlmUsageRecorder.OpenCall(
                turn.getWorkspaceId(),
                turn.getRunId(),
                turn.getAttempt(),
                UsageSourceType.CONVERSATION_TURN.name(),
                UsageSourceType.CONVERSATION_TURN,
                turn.getId(),
                turn.getAttempt(),
                null,
                ModelKind.CHAT,
                null,
                ADMITTED.upstreamModelId(),
                LlmPriceJson.read(ADMITTED.price()).orElseThrow(),
                bound));
    }

    /** Deletion waits for the second run or its call. The call must still be able to take the first run's budget. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldDeleteHistoryWhileTheSecondTurnOpensOrCompletesACall(boolean opening) throws Exception {
        long workspaceId = workspace.getId();
        WorkspaceTestFixtures.chooseTestBudgets(jdbc, workspaceId);
        var question = submit(main).question();
        submit(conversations.openThread(workspaceId, question.getId()));
        var first = claims.claimNext().orElseThrow();
        var second = claims.claimNext().orElseThrow();
        admit(first);
        admit(second);
        // History removal locks turns by PostgreSQL UUID order, independent of claim order.
        boolean firstIsLast = first.getId().toString().compareTo(second.getId().toString()) > 0;
        var last = firstIsLast ? first : second;
        var other = firstIsLast ? second : first;
        UUID call = Objects.requireNonNull(transactionTemplate.execute(tx -> {
            openCall(other, BigDecimal.ONE);
            return openCall(last, BigDecimal.ONE);
        }));

        var held = HeldTransaction.holdIn(
                transactionTemplate,
                jdbc,
                () -> {
                    if (opening) runs.requireCurrent(workspaceId, last.getId(), last.getRunId(), last.getAttempt());
                    else assertThat(usage.lockCall(call, workspaceId)).isPresent();
                },
                () -> {
                    if (opening) {
                        var price = LlmPriceJson.read(ADMITTED.price()).orElseThrow();
                        assertThat(budget.hold(
                                        workspaceId,
                                        UsageSourceType.CONVERSATION_TURN,
                                        price.fundingSource(),
                                        price.pricingState(),
                                        BigDecimal.ONE))
                                .isEqualTo(LlmBudgetHold.FITS);
                        openCall(last, BigDecimal.ONE);
                    } else {
                        assertThat(recorder.complete(
                                        call, workspaceId, new LlmUsageRecorder.CallUsage(100, 0, 0, 0, 0, 0)))
                                .isTrue();
                    }
                });
        var deletion =
                CompletableFuture.runAsync(() -> deletions.delete(workspaceId, account), Thread::startVirtualThread);
        held.commitAfter(deletion, () -> assertThat(deletion).isNotDone());
        deletion.get(20, TimeUnit.SECONDS);

        assertThat(jdbc.queryForList(
                        "SELECT call_state FROM llm_usage_event WHERE workspace_id = ? AND run_id IN (?, ?)",
                        String.class,
                        workspaceId,
                        first.getRunId(),
                        second.getRunId()))
                .containsExactlyInAnyOrderElementsOf(
                        opening ? List.of("SETTLED", "SETTLED", "SETTLED") : List.of("SETTLED", "ENDED"));
    }

    /** The call rows of one attempt in the usage ledger, summed. */
    private record Billed(int attempt, long inputTokens, int calls, String provenance, BigDecimal costUsd) {}

    private List<Billed> ledger(ConversationTurn turn) {
        return jdbc.query(
                "SELECT source_attempt, SUM(input_tokens), SUM(total_calls), MIN(usage_provenance), SUM(cost_usd)"
                        + " FROM llm_usage_event WHERE source_id = ? GROUP BY source_attempt ORDER BY source_attempt",
                (rs, row) -> new Billed(
                        rs.getInt(1),
                        rs.getLong(2),
                        rs.getInt(3),
                        Objects.requireNonNull(rs.getString(4)),
                        Objects.requireNonNull(rs.getBigDecimal(5))),
                turn.getId());
    }

    @Test
    void shouldKeepEachAttemptsCallsWhenATakenBackAttemptIsBilledAfterTheNextOneEnded() {
        ConversationTurn first = admittedTurn(Duration.ofMinutes(5));
        proxyCall(first, 30_000);
        ConversationTurnService.LostAttempt lost = Objects.requireNonNull(
                transactionTemplate.execute(status -> turns.requeueRunning(workspace.getId(), first.getConversationId())
                        .orElseThrow()));
        ConversationReceipts.awaitSettled(jdbc);
        ConversationTurn second = claims.claimNext().orElseThrow();
        admit(second);
        proxyCall(second, 70_000);
        end(second, ConversationTurn.Status.DONE, List.of());

        // The billing of the taken-back attempt runs again after the turn's next attempt ended.
        completion.billTakenBack(new ConversationLedgerEvents.AttemptTakenBack(
                workspace.getId(), first.getId(), lost.attempt(), lost.admission(), lost.startedAt(), lost.lostAt()));

        ConversationTurn row = turnRepository.findById(first.getId()).orElseThrow();
        assertThat(row.getAttempt()).isEqualTo(2);
        assertThat(ledger(first))
                .extracting(Billed::attempt, Billed::inputTokens)
                .containsExactly(tuple(1, 30_000L), tuple(2, 70_000L));
    }

    @Test
    void shouldBillEveryProxiedCallOfTheAttemptWhenItEnds() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        proxyCall(turn, 50_000);
        proxyCall(turn, 50_000);

        completion.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnCompletion.Ending(ConversationTurn.Status.DONE, List.of(), null, null, null, null));

        assertThat(ledger(turn)).singleElement().satisfies(row -> {
            assertThat(row.attempt()).isEqualTo(1);
            assertThat(row.inputTokens()).as("the sum of the proxy's calls").isEqualTo(100_000);
            assertThat(row.provenance()).isEqualTo("PROXY");
            assertThat(row.calls()).isEqualTo(2);
            assertThat(row.costUsd()).isEqualByComparingTo("1.00");
        });
    }

    @Test
    void shouldBillNothingWhenTheAttemptMadeNoCall() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));

        completion.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.FAILED, List.of(), "broken", null, null, null));

        assertThat(ledger(turn)).isEmpty();
    }

    @Test
    void shouldRecordWhyTheAttemptFailedOnTheTurnWhenItEndsFailed() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        proxyCall(turn, 50_000);

        completion.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.FAILED,
                        List.of(),
                        "Hephaestus could not finish this reply.",
                        "its Hephaestus host reported ERROR: provider_unavailable",
                        new ModelCallFailure("upstream_status", 503),
                        null));

        ConversationTurn row = turnRepository.findById(turn.getId()).orElseThrow();
        assertThat(row.getStatus()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(row.getFailureCause()).isEqualTo("its Hephaestus host reported ERROR: provider_unavailable");
        assertThat(row.getFailedCall()).isEqualTo("upstream_status");
        assertThat(row.getFailedCallStatus()).isEqualTo(503);
        assertThat(ledger(turn))
                .as("the model call that completed before it failed")
                .singleElement()
                .extracting(Billed::calls)
                .isEqualTo(1);
    }

    @Test
    void shouldCutACauseAndACallKindToTheirColumnsAndStillEndTheTurn() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));

        completion.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.FAILED,
                        List.of(),
                        "Hephaestus could not finish this reply.",
                        "c".repeat(300),
                        new ModelCallFailure("k".repeat(100), null),
                        null));

        ConversationTurn row = turnRepository.findById(turn.getId()).orElseThrow();
        assertThat(row.getStatus()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(row.getFailureCause()).isEqualTo("c".repeat(200));
        assertThat(row.getFailedCall()).isEqualTo("k".repeat(64));
    }

    @Test
    void shouldRecordNoFailureOnTheTurnWhenItEndsDone() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));

        completion.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(),
                        null,
                        null,
                        new ModelCallFailure("upstream_idle", 200),
                        null));

        ConversationTurn row = turnRepository.findById(turn.getId()).orElseThrow();
        assertThat(row.getStatus()).isEqualTo(ConversationTurn.Status.DONE);
        assertThat(row.getFailureCause()).isNull();
        assertThat(row.getFailedCall())
                .as("a retried call that failed does not fail the turn")
                .isNull();
        assertThat(row.getFailedCallStatus()).isNull();
    }

    @Test
    void shouldCountAnEndedTurnByTheKindOfFailureItsSandboxReportedWhenItEnds() {
        ConversationTurn failed = admittedTurn(Duration.ofMinutes(5));
        double cutBefore = completed("failed", "output_limit");
        double doneBefore = completed("success", "none");

        completion.end(
                failed.getWorkspaceId(),
                failed.getId(),
                failed.getAttempt(),
                Objects.requireNonNull(failed.getRunId()),
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.FAILED,
                        List.of(),
                        "Hephaestus could not finish this reply. Try again.",
                        ConversationTurn.SANDBOX_REPORTED_CAUSE + "ERROR: output_limit",
                        null,
                        null));
        end(admittedTurn(Duration.ofMinutes(5)), ConversationTurn.Status.DONE, List.of());

        assertThat(completed("failed", "output_limit")).isEqualTo(cutBefore + 1);
        assertThat(completed("success", "none"))
                .as("a turn that did not fail carries no kind of failure")
                .isEqualTo(doneBefore + 1);
    }

    /** How many ended turns the completed counter holds for the outcome and the kind of failure. */
    private double completed(String outcome, String detail) {
        Counter counter = metrics.find(AgentMetrics.CONVERSATION_TURN_COMPLETED)
                .tags("outcome", outcome, "detail", detail)
                .counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void shouldBillEachLostAttemptFromTheProxyWhenTheReaperTakesItsLeaseBack() {
        ConversationTurn first = admittedTurn(Duration.ofSeconds(-1));
        jdbc.update(
                "UPDATE conversation_turn SET queued_at = now() - interval '10 minutes' WHERE id = ?", first.getId());
        Instant queuedBeforeLoss =
                turnRepository.findById(first.getId()).orElseThrow().getQueuedAt();
        proxyCall(first, 30_000);

        reaper.reap();

        ConversationTurn requeued = turnRepository.findById(first.getId()).orElseThrow();
        assertThat(requeued.getStatus()).isEqualTo(ConversationTurn.Status.QUEUED);
        assertThat(requeued.getQueuedAt()).isAfter(queuedBeforeLoss);
        ConversationTurn second = claims.claimNext().orElseThrow();
        admit(second);
        expire(second);
        proxyCall(second, 70_000);

        reaper.reap();

        assertThat(turnRepository.findById(first.getId()).orElseThrow().getStatus())
                .isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(ledger(first))
                .extracting(Billed::attempt, Billed::inputTokens)
                .containsExactly(tuple(1, 30_000L), tuple(2, 70_000L));
    }

    /** The cost of every attempt billed so far, as the cost metric records it: how many, and their sum in USD. */
    private record Costs(long count, double totalUsd) {}

    private Costs costs() {
        DistributionSummary summary =
                metrics.find(AgentMetrics.CONVERSATION_TURN_COST).summary();
        return summary == null ? new Costs(0, 0) : new Costs(summary.count(), summary.totalAmount());
    }

    private ConversationLedgerEvents.AttemptTakenBack takenBack(ConversationTurn turn) {
        Instant now = Instant.now();
        return new ConversationLedgerEvents.AttemptTakenBack(
                turn.getWorkspaceId(), turn.getId(), turn.getAttempt(), null, now.minusSeconds(60), now);
    }

    /** Deletes only the turn row: entries and copies that name it are unlinked, its usage rows stay. */
    private void deleteTurnRow(ConversationTurn turn) {
        ConversationReceipts.awaitSettled(jdbc);
        assertThat(schemaOwner.update("DELETE FROM conversation_turn WHERE id = ?", turn.getId()))
                .isEqualTo(1);
    }

    /** Deletes the turn as a person's erasure does, which also re-points its usage rows (AgentPersonDataCatalog). */
    private void erase(ConversationTurn turn) {
        deleteTurnRow(turn);
        schemaOwner.update(
                "UPDATE llm_usage_event SET source_id = gen_random_uuid(), review_id = NULL WHERE source_id = ?",
                turn.getId());
    }

    @Test
    void shouldBillATakenBackAttemptWhoseTurnIsStillThere() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        proxyCall(turn, 30_000);
        ConversationReceipts.awaitSettled(jdbc);
        Costs before = costs();

        completion.billTakenBack(takenBack(turn));

        Costs after = costs();
        assertThat(after.count() - before.count()).isEqualTo(1);
        assertThat(after.totalUsd() - before.totalUsd()).isCloseTo(0.30, within(1e-9));
    }

    @Test
    void shouldRecordTheCostOfATakenBackAttemptWhoseTurnIsGoneWhileItsUsageRowsStillNameIt() {
        // Only the turn row goes; its usage rows keep naming it, so their cost is still recorded.
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        proxyCall(turn, 30_000);
        deleteTurnRow(turn);
        Costs before = costs();

        completion.billTakenBack(takenBack(turn));

        Costs after = costs();
        assertThat(after.count() - before.count()).as("the call is still owed").isEqualTo(1);
        assertThat(after.totalUsd() - before.totalUsd()).isCloseTo(0.30, within(1e-9));
        assertThat(ledger(turn))
                .extracting(Billed::attempt, Billed::inputTokens)
                .containsExactly(tuple(1, 30_000L));
        assertThat(turnRepository.findById(turn.getId()))
                .as("the turn is not re-created")
                .isEmpty();
        assertThat(ConversationReceipts.failed(jdbc)).isZero();
    }

    @Test
    void shouldRecordNothingForATakenBackAttemptWhoseTurnWasErasedBeforeItMadeACall() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        erase(turn);
        Costs before = costs();

        completion.billTakenBack(takenBack(turn));

        assertThat(costs()).isEqualTo(before);
        assertThat(ledger(turn)).isEmpty();
    }

    @Test
    void shouldCompleteWithoutRecordingCostWhenAPersonsErasureDetachedTheUsageRowsOfTheTurn() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        proxyCall(turn, 30_000);
        erase(turn);
        Costs before = costs();

        completion.billTakenBack(takenBack(turn));

        assertThat(costs()).as("no row is linked to the erased turn").isEqualTo(before);
        assertThat(ledger(turn)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM llm_usage_event WHERE workspace_id = ?"
                                + " AND source_type = 'CONVERSATION_TURN' AND input_tokens = 30000 AND source_id <> ?",
                        Integer.class,
                        turn.getWorkspaceId(),
                        turn.getId()))
                .as("the rows stay, detached from the turn")
                .isPositive();
        assertThat(turnRepository.findById(turn.getId())).isEmpty();
        ConversationReceipts.awaitSettled(jdbc);
        assertThat(ConversationReceipts.failed(jdbc)).isZero();
    }

    @Test
    void shouldLeaveTheClaimUnlinkedAndWriteNoReceiptWhenSettlingForAnErasedTurn() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        UUID called = claimed(turn);
        // No read finds the unlinked claim, so this proves the early return; the unit test covers the answer read.
        deleteTurnRow(turn);
        Instant now = Instant.now();

        completion.settle(new ConversationReceiptsDue(
                turn.getWorkspaceId(),
                turn.getId(),
                now.minusSeconds(60),
                now,
                Set.of(),
                Set.of(),
                ConversationCopyOutcome.UNCONFIRMED,
                "unconfirmed",
                "failed"));

        assertThat(settled(called))
                .as("no receipt names the erased turn")
                .isEqualTo("UNCONFIRMED/WRITE_STARTED/false/-");
        assertThat(jdbc.queryForObject(
                        "SELECT conversation_turn_id IS NULL FROM feedback_copy WHERE feedback_id = ?",
                        Boolean.class,
                        called))
                .isTrue();
        assertThat(ConversationReceipts.failed(jdbc)).isZero();
    }

    @Test
    void shouldReadNoAnswerOfAnErasedTurnInsteadOfFailing() {
        ConversationTurn turn = admittedTurn(Duration.ofMinutes(5));
        UUID called = claimed(turn);
        end(turn, ConversationTurn.Status.DONE, showing(called, "mea1b2c3"));
        assertThat(turns.findAnswer(turn.getWorkspaceId(), turn.getId()))
                .hasValueSatisfying(answer -> assertThat(answer.shownIn()).containsKey(called));
        erase(turn);

        assertThat(turns.findAnswer(turn.getWorkspaceId(), turn.getId())).isEmpty();
        assertThat(turns.find(turn.getWorkspaceId(), turn.getId())).isEmpty();
    }
}
