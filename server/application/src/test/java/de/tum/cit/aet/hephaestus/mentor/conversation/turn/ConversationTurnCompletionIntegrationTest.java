package de.tum.cit.aet.hephaestus.mentor.conversation.turn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunsFixtures;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceJson;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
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
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.EventPublication;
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
    private ApplicationContext beans;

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

    @Autowired
    private ConversationReceiptAnswers answers;

    @Autowired
    private RunModelUsage usage;

    /** A fixture deletes a turn as the owner of the schema: the application role cannot. */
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
    /** What {@link #counted} counts. The registry of the application also counts the turns of other tests. */
    private final MeterRegistry counts = new SimpleMeterRegistry();

    private ConversationTurnCompletion counted;
    /** The turn of {@link #admittedTurn}. */
    private UUID asked = UUID.randomUUID();

    @BeforeEach
    void setUpLedger() {
        counted = new ConversationTurnCompletion(turns, feedback, answers, usage, counts, Clock.systemUTC(), beans);
        User developer = persistUser("ask-billing-developer");
        workspace = createWorkspace("ask-billing", "Hephaestus", "ask-org", AccountType.ORG, developer);
        account = accountId(developer);
        main = conversations.findOrCreateMain(workspace.getId(), account);
    }

    @Test
    void shouldEndTheRunWithItsTurnsOutcomeAndRecordAFailureOnlyOnAFailedTurn() {
        for (var expected : List.of(
                Map.entry(ConversationTurn.Status.DONE, "COMPLETED"),
                Map.entry(ConversationTurn.Status.FAILED, "FAILED"),
                Map.entry(ConversationTurn.Status.STOPPED, "CANCELLED"))) {
            var outcome = expected.getKey();
            ConversationTurn turn = admittedTurn();
            if (outcome == ConversationTurn.Status.STOPPED) turns.stop(workspace.getId(), turn.getId());
            end(turn, outcome, List.of());
            assertThat(turnRepository.findById(turn.getId()).orElseThrow().getStatus())
                    .isEqualTo(outcome);
            assertThat(jdbc.queryForObject(
                            "SELECT stop_reason FROM agent_run WHERE id=? AND workspace_id=?",
                            String.class,
                            turn.getRunId(),
                            turn.getWorkspaceId()))
                    .as("the run of a turn that ends %s", outcome)
                    .isEqualTo(expected.getValue());
        }

        ConversationTurn retried = admittedTurn();
        endCounted(
                retried,
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(),
                        null,
                        null,
                        new ModelCallFailure("upstream_idle", 200),
                        null));

        ConversationTurn done = turnRepository.findById(retried.getId()).orElseThrow();
        assertThat(done.getStatus()).isEqualTo(ConversationTurn.Status.DONE);
        assertThat(done.getFailureCause()).isNull();
        assertThat(done.getFailedCall())
                .as("a retried call that failed does not fail the turn")
                .isNull();
        assertThat(done.getFailedCallStatus()).isNull();
        assertThat(completed("success", "none"))
                .as("a turn that did not fail carries no kind of failure")
                .isEqualTo(1);

        endCounted(
                admittedTurn(),
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.FAILED,
                        List.of(),
                        "Hephaestus could not finish this reply. Try again.",
                        ConversationTurn.SANDBOX_REPORTED_CAUSE + "ERROR: output_limit",
                        null,
                        null));
        assertThat(completed("failed", "output_limit"))
                .as("the kind of failure that the sandbox reported")
                .isEqualTo(1);

        ConversationTurn wordy = admittedTurn();
        end(
                wordy,
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.FAILED,
                        List.of(),
                        "Hephaestus could not finish this reply.",
                        "c".repeat(300),
                        new ModelCallFailure("k".repeat(100), null),
                        null));

        ConversationTurn cut = turnRepository.findById(wordy.getId()).orElseThrow();
        assertThat(cut.getStatus())
                .as("a turn whose cause is longer than its column")
                .isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(cut.getFailureCause()).isEqualTo("c".repeat(200));
        assertThat(cut.getFailedCall()).isEqualTo("k".repeat(64));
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
        end(
                turn,
                new ConversationTurnCompletion.Ending(
                        outcome, entries, outcome == ConversationTurn.Status.FAILED ? "x" : null, null, null, null));
    }

    private void end(ConversationTurn turn, ConversationTurnCompletion.Ending ending) {
        completion.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                ending);
    }

    private void endCounted(ConversationTurn turn, ConversationTurnCompletion.Ending ending) {
        transactionTemplate.executeWithoutResult(status -> counted.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                ending));
    }

    private boolean isReceiptOfTheTurn(EventPublication publication) {
        return publication.getEvent() instanceof ConversationReceiptsDue due
                && due.turnId().equals(asked);
    }

    /** The feedback's state, its copy's state, whether a receipt settled the copy, and the answer it names. */
    private String settled(UUID feedbackId) {
        ConversationReceipts.awaitSettled(jdbc, asked);
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT f.state||'/'||c.state||'/'||(c.posted_at IS NOT NULL OR c.last_error IS NOT NULL)||'/'"
                        + "||COALESCE((SELECT e.payload->>'id' FROM conversation_entry e WHERE e.id=c.conversation_entry_id),'-')"
                        + " FROM feedback f JOIN feedback_copy c ON c.feedback_id=f.id WHERE f.id=?",
                String.class,
                feedbackId));
    }

    /**
     * Ends the attempt while the database ends the statement that records the receipt of this feedback, as a database
     * that restarts does.
     */
    private void endWithoutAReceipt(ConversationTurn turn, UUID feedbackId, List<JsonNode> entries) throws Exception {
        var holder = new AtomicInteger();
        var row = HeldTransaction.holdIn(transactionTemplate, jdbc, () -> {
            holder.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
            jdbc.queryForList("SELECT id FROM feedback WHERE id = ? FOR NO KEY UPDATE", feedbackId);
        });
        var ending = CompletableFuture.runAsync(
                () -> end(turn, ConversationTurn.Status.DONE, entries), Thread::startVirtualThread);
        // The end does not need the row. Only the receipt waits for it.
        row.commitAfter(
                new CompletableFuture<>(),
                () -> jdbc.queryForList(
                        "SELECT pg_cancel_backend(pid) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                        holder.get()));
        ending.get(30, TimeUnit.SECONDS);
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
    void shouldSettleAReceiptAfterItsFailedPublicationRunsAgainAndAfterARestart() throws Exception {
        ConversationTurn turn = admittedTurn();
        UUID shown = claimed(turn);

        endWithoutAReceipt(turn, shown, showing(shown, "m7a1b2c3"));

        assertThat(settled(shown)).as("the receipt failed").isEqualTo("UNCONFIRMED/WRITE_STARTED/false/-");
        assertThat(ConversationReceipts.failed(jdbc, asked)).isPositive();

        DuePublications.age(jdbc, ConversationReceiptsDue.class, "turnId", asked);
        failedPublications.resubmit(
                ResubmissionOptions.defaults().withMinAge(Duration.ZERO).withFilter(this::isReceiptOfTheTurn));

        assertThat(settled(shown)).isEqualTo("DELIVERED/POSTED/true/m7a1b2c3");

        ConversationTurn next = admittedTurn();
        UUID restarted = claimed(next);
        // The process dies after the end committed and before the receipt was stored.
        endWithoutAReceipt(next, restarted, showing(restarted, "m8a1b2c3"));
        assertThat(settled(restarted)).as("the process died").isEqualTo("UNCONFIRMED/WRITE_STARTED/false/-");

        // A process that dies leaves its publication in processing. The staleness check marks it failed, and
        // redelivery takes it.
        assertThat(jdbc.update(
                        "UPDATE event_publication SET status = 'PROCESSING' WHERE completion_date IS NULL"
                                + " AND event_type = ? AND serialized_event::jsonb ->> 'turnId' = ?",
                        ConversationReceiptsDue.class.getName(),
                        asked.toString()))
                .isEqualTo(1);
        DuePublications.age(jdbc, ConversationReceiptsDue.class, "turnId", asked);
        publicationRegistry.markStalePublicationsFailed(status -> Duration.ofMinutes(15));
        failedPublications.resubmit(
                ResubmissionOptions.defaults().withMinAge(Duration.ZERO).withFilter(this::isReceiptOfTheTurn));

        assertThat(settled(restarted)).as("after the restart").isEqualTo("DELIVERED/POSTED/true/m8a1b2c3");
    }

    @Test
    void shouldLogAnEndedTurnOnceAndLeaveNoTraceOfAnEndThatRollsBack() {
        ConversationTurn turn = admittedTurn();
        UUID shown = claimed(turn);

        try (var logs = new LogCapture(ConversationTurnCompletion.class)) {
            transactionTemplate.executeWithoutResult(status -> {
                end(turn, ConversationTurn.Status.DONE, showing(shown, "m6a1b2c3"));
                status.setRollbackOnly();
            });
            assertThat(endedLogs(logs, turn)).isEmpty();
            assertThat(settled(shown)).as("no receipt is due").isEqualTo("UNCONFIRMED/WRITE_STARTED/false/-");
            assertThat(turnRepository.findById(turn.getId()).orElseThrow().getStatus())
                    .isEqualTo(ConversationTurn.Status.RUNNING);

            end(turn, ConversationTurn.Status.DONE, showing(shown, "m6a1b2c3"));

            assertThat(endedLogs(logs, turn))
                    .singleElement()
                    .satisfies(fields -> assertThat(fields).containsEntry("turn.outcome", "done"));
        }
    }

    private static List<Map<String, String>> endedLogs(LogCapture logs, ConversationTurn turn) {
        return logs.events("conversation.turn.ended").stream()
                .filter(fields -> turn.getId().toString().equals(fields.get("turn.id")))
                .toList();
    }

    /** Each way in which an attempt ends settles the feedback that it called and the feedback that it never showed. */
    @Test
    void shouldSettleWhatAnAttemptClaimedByWhatItsAnswerShowedAndHowItEnded() {
        ConversationTurn done = admittedTurn();
        UUID shown = claimed(done);
        UUID notShown = claimed(done);

        end(done, ConversationTurn.Status.DONE, showing(shown, "m0a1b2c3"));

        assertThat(settled(shown)).as("shown by an answer that is done").isEqualTo("DELIVERED/POSTED/true/m0a1b2c3");
        assertThat(settled(notShown)).as("the answer never showed it").isEqualTo("FAILED/FAILED/true/-");

        ConversationTurn failed = admittedTurn();
        UUID called = claimed(failed);
        UUID neverCalled = claimed(failed);

        end(failed, ConversationTurn.Status.FAILED, showing(called, "m1a1b2c3"));

        assertThat(settled(called))
                .as("called by an attempt that failed")
                .isEqualTo("UNCONFIRMED/WRITE_STARTED/true/-");
        assertThat(settled(neverCalled))
                .as("never called by an attempt that failed")
                .isEqualTo("FAILED/FAILED/true/-");

        ConversationTurn stopped = admittedTurn();
        UUID interrupted = claimed(stopped);
        turns.stop(workspace.getId(), stopped.getId());

        end(stopped, ConversationTurn.Status.STOPPED, showing(interrupted, "m2a1b2c3"));

        assertThat(settled(interrupted))
                .as("shown by an answer that the developer stopped")
                .isEqualTo("UNCONFIRMED/WRITE_STARTED/true/-");

        ConversationTurn taken = admittedTurn();
        UUID uncertain = claimed(taken);
        ConversationTurn running = turnRepository.findById(taken.getId()).orElseThrow();
        ConversationTurnService.LostAttempt lost = transactionTemplate.execute(
                status -> turns.requeueRunning(workspace.getId(), running.getConversationId())
                        .orElseThrow());

        assertThat(Objects.requireNonNull(lost).attempt()).isEqualTo(running.getAttempt());
        assertThat(settled(uncertain))
                .as("the host of a taken-back attempt may have shown the words, so they are never shown again")
                .isEqualTo("UNCONFIRMED/WRITE_STARTED/true/-");
    }

    /**
     * #5238: an erasure step that completes during the attempt no longer decides the attempt's end. The step holds the
     * context fence of the workspaces it selects and revokes their sandboxes, so an attempt there cannot end
     * ({@code TurnSandboxRunKindIntegrationTest}). An end that arrives comes from a workspace the step did not fence: the
     * turn ends done, and the feedback it showed is delivered. An erasure receipt alone never fails a turn.
     */
    @Test
    void shouldDeliverTheFeedbackOfATurnThatEndsWhileAnErasureOfAnotherWorkspaceCompletes() {
        ConversationTurn turn = admittedTurn();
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

    /**
     * A tool call holds the turn, as a claim's does, while the end waits for the turn. A claim stamped after the end
     * started commits before the tool call lets the turn go. The end reads its cutoff after it takes the turn, so the
     * cutoff follows every claim that committed while it waited: a cutoff read before the lock, or the transaction's
     * start, precedes this claim.
     */
    @Test
    void shouldSettleAClaimThatCommittedWhileTheEndWaitedForTheTurn() throws Exception {
        ConversationTurn turn = admittedTurn();
        UUID called = UUID.randomUUID();
        var toolCall = HeldTransaction.holdIn(
                transactionTemplate,
                jdbc,
                () -> jdbc.queryForList("SELECT id FROM conversation_turn WHERE id = ? FOR SHARE", turn.getId()));
        var ending = CompletableFuture.runAsync(
                () -> end(turn, ConversationTurn.Status.DONE, showing(called, "m5a1b2c3")), Thread::startVirtualThread);
        toolCall.commitAfter(ending, () -> {
            assertThat(ending).as("the end waits for the turn").isNotDone();
            ConversationFeedbackRows.claimedBy(jdbc, workspace.getId(), account, turn.getId(), "Pin images.", called);
        });
        ending.get(30, TimeUnit.SECONDS);

        assertThat(settled(called)).isEqualTo("DELIVERED/POSTED/true/m5a1b2c3");
    }

    @Test
    void shouldSettleALostAttemptsClaimUnconfirmedSoItsRetryCannotClaimItAgain() {
        ConversationTurn first = admittedTurn();
        UUID called = claimed(first);

        lose(first);

        assertThat(settled(called)).isEqualTo("UNCONFIRMED/WRITE_STARTED/true/-");
        ConversationTurn second = claims.claimNextOf(main).orElseThrow();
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
    void shouldShowRequeueAndBillEachLostAttemptUntilTheTurnRanOutOfThem() {
        ConversationTurn first = admittedTurn();
        jdbc.update(
                "UPDATE conversation_turn SET queued_at = now() - interval '10 minutes' WHERE id = ?", first.getId());
        Instant queuedBeforeLoss =
                turnRepository.findById(first.getId()).orElseThrow().getQueuedAt();
        assertThat(read(first).phase()).isEqualTo(ConversationTurn.Phase.STARTING);
        assertThat(read(first).maxAttempts()).isEqualTo(ConversationTurn.MAX_ATTEMPTS);

        proxyCall(first, 30_000);
        assertThat(read(first).phase()).isEqualTo(ConversationTurn.Phase.WORKING);

        lose(first);

        ConversationTurn requeued = turnRepository.findById(first.getId()).orElseThrow();
        assertThat(requeued.getStatus()).isEqualTo(ConversationTurn.Status.QUEUED);
        assertThat(requeued.getQueuedAt()).isAfter(queuedBeforeLoss);
        ConversationTurn second = claims.claimNextOf(main).orElseThrow();
        assertThat(second.getAttempt()).isEqualTo(2);
        admit(second);
        assertThat(read(second).phase())
                .as("the lost attempt's call does not count for its retry")
                .isEqualTo(ConversationTurn.Phase.STARTING);
        proxyCall(second, 70_000);
        assertThat(read(second).phase()).isEqualTo(ConversationTurn.Phase.WORKING);

        lose(second);

        ConversationTurnDTO failed = read(second);
        assertThat(failed.status()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(failed.phase()).isNull();
        assertThat(failed.failureReason()).isEqualTo(ConversationTurn.FailureReason.ATTEMPTS_EXHAUSTED);
        assertThat(ledger(first))
                .extracting(Billed::attempt, Billed::inputTokens)
                .containsExactly(tuple(1, 30_000L), tuple(2, 70_000L));
    }

    private ConversationTurnDTO read(ConversationTurn turn) {
        return timeline.turn(workspace.getId(), account, turn.getId());
    }

    /** A claimed attempt admitted at {@link #ADMITTED}'s rates. */
    private ConversationTurn admittedTurn() {
        ConversationTurn turn = claims.claim(turns.submit(
                        workspace.getId(),
                        main.getId(),
                        new ConversationTurnService.Question(
                                ConversationTurn.Surface.APP,
                                "Question",
                                UUID.randomUUID().toString(),
                                null,
                                null))
                .turn());
        asked = turn.getId();
        admit(turn);
        return turn;
    }

    /** The host of the attempt is gone: its lease runs out, and the reaper takes the run back. */
    private void lose(ConversationTurn turn) {
        claims.expireLease(turn);
        AgentRunsFixtures.reaperOf(beans, Objects.requireNonNull(turn.getRunId()))
                .reap();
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
            UUID call = recorder.open(new LlmUsageRecorder.OpenCall(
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
                    null));
            recorder.complete(call, turn.getWorkspaceId(), new LlmUsageRecorder.CallUsage(input, 10, 0, 0, 0, 0));
        });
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
        ConversationTurn first = admittedTurn();
        proxyCall(first, 30_000);
        ConversationTurnService.LostAttempt lost = Objects.requireNonNull(
                transactionTemplate.execute(status -> turns.requeueRunning(workspace.getId(), first.getConversationId())
                        .orElseThrow()));
        ConversationReceipts.awaitSettled(jdbc, asked);
        ConversationTurn second = claims.claimNextOf(main).orElseThrow();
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
    void shouldBillEveryProxiedCallOfAnAttemptThatEndsAndNothingWithoutACall() {
        ConversationTurn turn = admittedTurn();
        proxyCall(turn, 50_000);
        proxyCall(turn, 50_000);

        end(turn, ConversationTurn.Status.DONE, List.of());

        assertThat(ledger(turn)).singleElement().satisfies(row -> {
            assertThat(row.attempt()).isEqualTo(1);
            assertThat(row.inputTokens()).as("the sum of the proxy's calls").isEqualTo(100_000);
            assertThat(row.provenance()).isEqualTo("PROXY");
            assertThat(row.calls()).isEqualTo(2);
            assertThat(row.costUsd()).isEqualByComparingTo("1.00");
        });

        ConversationTurn failing = admittedTurn();
        proxyCall(failing, 50_000);

        end(
                failing,
                new ConversationTurnCompletion.Ending(
                        ConversationTurn.Status.FAILED,
                        List.of(),
                        "Hephaestus could not finish this reply.",
                        "its Hephaestus host reported ERROR: provider_unavailable",
                        new ModelCallFailure("upstream_status", 503),
                        null));

        ConversationTurn failed = turnRepository.findById(failing.getId()).orElseThrow();
        assertThat(failed.getStatus()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(failed.getFailureCause()).isEqualTo("its Hephaestus host reported ERROR: provider_unavailable");
        assertThat(failed.getFailedCall()).isEqualTo("upstream_status");
        assertThat(failed.getFailedCallStatus()).isEqualTo(503);
        assertThat(ledger(failing))
                .as("the model call that completed before it failed")
                .singleElement()
                .extracting(Billed::calls)
                .isEqualTo(1);

        ConversationTurn silent = admittedTurn();

        end(silent, ConversationTurn.Status.FAILED, List.of());

        assertThat(ledger(silent)).as("an attempt that made no call").isEmpty();
    }

    /** How many ended turns the completed counter holds for the outcome and the kind of failure. */
    private double completed(String outcome, String detail) {
        Counter counter = counts.find(AgentMetrics.CONVERSATION_TURN_COMPLETED)
                .tags("outcome", outcome, "detail", detail)
                .counter();
        return counter == null ? 0 : counter.count();
    }

    /** The cost of every attempt billed so far, as the cost metric records it: how many, and their sum in USD. */
    private record Costs(long count, double totalUsd) {}

    private Costs costs() {
        DistributionSummary summary =
                counts.find(AgentMetrics.CONVERSATION_TURN_COST).summary();
        return summary == null ? new Costs(0, 0) : new Costs(summary.count(), summary.totalAmount());
    }

    private ConversationLedgerEvents.AttemptTakenBack takenBack(ConversationTurn turn) {
        Instant now = Instant.now();
        return new ConversationLedgerEvents.AttemptTakenBack(
                turn.getWorkspaceId(), turn.getId(), turn.getAttempt(), null, now.minusSeconds(60), now);
    }

    /** Deletes only the turn row: entries and copies that name it are unlinked, its usage rows stay. */
    private void deleteTurnRow(ConversationTurn turn) {
        ConversationReceipts.awaitSettled(jdbc, asked);
        assertThat(schemaOwner.update("DELETE FROM conversation_turn WHERE id = ?", turn.getId()))
                .isEqualTo(1);
    }

    /** A turn whose row went leaves its run leased, so the next question needs a conversation of its own. */
    private void askInAnotherConversation() {
        User member = persistUser("ask-billing-member");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        account = accountId(member);
        main = conversations.findOrCreateMain(workspace.getId(), account);
    }

    /** Deletes the turn as a person's erasure does, which also re-points its usage rows (AgentPersonDataCatalog). */
    private void erase(ConversationTurn turn) {
        deleteTurnRow(turn);
        schemaOwner.update(
                "UPDATE llm_usage_event SET source_id = gen_random_uuid(), review_id = NULL WHERE source_id = ?",
                turn.getId());
    }

    /**
     * The billing of a taken-back attempt runs after its turn went. Only the turn row goes: the usage rows keep naming
     * it, so their cost is still recorded. A person's erasure detaches the usage rows too, so nothing is recorded.
     */
    @Test
    void shouldRecordTheCostOfATakenBackAttemptOnlyWhileItsUsageRowsNameItsTurn() {
        ConversationTurn gone = admittedTurn();
        proxyCall(gone, 30_000);
        deleteTurnRow(gone);
        assertBillsTakenBack("the turn row is gone", gone, true);
        assertThat(ledger(gone))
                .extracting(Billed::attempt, Billed::inputTokens)
                .containsExactly(tuple(1, 30_000L));
        assertThat(turnRepository.findById(gone.getId()))
                .as("the turn is not re-created")
                .isEmpty();
        assertThat(ConversationReceipts.failed(jdbc, asked)).isZero();

        askInAnotherConversation();
        ConversationTurn silent = admittedTurn();
        erase(silent);
        assertBillsTakenBack("the turn was erased before it made a call", silent, false);
        assertThat(ledger(silent)).isEmpty();

        askInAnotherConversation();
        ConversationTurn detached = admittedTurn();
        proxyCall(detached, 31_000);
        erase(detached);
        assertBillsTakenBack("the erasure detached the usage rows of the turn", detached, false);
        assertThat(ledger(detached)).isEmpty();
        // No other turn of this test has a call of 31,000 tokens.
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM llm_usage_event WHERE workspace_id = ?"
                                + " AND source_type = 'CONVERSATION_TURN' AND input_tokens = 31000 AND source_id <> ?",
                        Integer.class,
                        detached.getWorkspaceId(),
                        detached.getId()))
                .as("the rows stay, detached from the turn")
                .isPositive();
        assertThat(turnRepository.findById(detached.getId())).isEmpty();
        ConversationReceipts.awaitSettled(jdbc, asked);
        assertThat(ConversationReceipts.failed(jdbc, asked)).isZero();

        askInAnotherConversation();
        ConversationTurn standing = admittedTurn();
        proxyCall(standing, 30_000);
        ConversationReceipts.awaitSettled(jdbc, asked);
        assertBillsTakenBack("the turn is still there", standing, true);
    }

    /** Bills the taken-back attempt, whose one call of 30,000 tokens costs $0.30, and compares the cost metric. */
    private void assertBillsTakenBack(String name, ConversationTurn turn, boolean owed) {
        Costs before = costs();

        transactionTemplate.executeWithoutResult(status -> counted.billTakenBack(takenBack(turn)));

        Costs after = costs();
        assertThat(after.count() - before.count()).as(name).isEqualTo(owed ? 1 : 0);
        assertThat(after.totalUsd() - before.totalUsd()).as(name).isCloseTo(owed ? 0.30 : 0, within(1e-9));
    }

    @Test
    void shouldWriteNoReceiptForAnErasedTurnAndReadNoAnswerOfIt() {
        ConversationTurn turn = admittedTurn();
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
        assertThat(ConversationReceipts.failed(jdbc, asked)).isZero();

        askInAnotherConversation();
        ConversationTurn answered = admittedTurn();
        UUID shown = claimed(answered);
        end(answered, ConversationTurn.Status.DONE, showing(shown, "mea1b2c3"));
        assertThat(turns.findAnswer(answered.getWorkspaceId(), answered.getId()))
                .hasValueSatisfying(answer -> assertThat(answer.shownIn()).containsKey(shown));
        erase(answered);

        assertThat(turns.findAnswer(answered.getWorkspaceId(), answered.getId()))
                .as("the answer of an erased turn")
                .isEmpty();
        assertThat(turns.find(answered.getWorkspaceId(), answered.getId())).isEmpty();
    }
}
