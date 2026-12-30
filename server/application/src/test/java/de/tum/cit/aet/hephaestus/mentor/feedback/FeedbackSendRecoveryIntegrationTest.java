package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackSendAdapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionBacklogSampler;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyNotSentReason;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.LookupPresence;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.adapter.ConnectionResultErasure;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class FeedbackSendRecoveryIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    /** The work that {@link #workEvidence} names for this test's item. */
    private static final String TARGET = "github:123#31";

    @Autowired
    private ConnectionProblemRecorder connectionProblems;

    @Autowired
    private ConversationContextLocks contextLocks;

    @Autowired
    private ConnectionResultErasure resultErasure;

    @Autowired
    private FeedbackCopyCleanupCustody custody;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private WebTestClient client;

    @Autowired
    private MeetingTransactions meetings;

    @Test
    void shouldSettleTheUncertainWriteBeforeItsOwnWithdrawalRuns() {
        prepare(true);
        var uncertain = leaveNoteUncertain();

        withdraw();
        assertThat(Boolean.TRUE.equals(new TransactionTemplate(transactionManager)
                        .execute(status -> sendQueue.awaitingWriteProof(
                                sends.findById(feedbackId).orElseThrow()))))
                .isTrue();
        sender.send(workspace.getId(), feedbackId);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);

        store.recheck(workspace.getId(), feedbackId, developerId);
        sender.send(workspace.getId(), feedbackId);
        assertThat(resolution(uncertain)).isEqualTo("FOUND");
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.RETRACT);
        sender.send(workspace.getId(), feedbackId);

        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.RETRACTED);
    }

    @ParameterizedTest(name = "{0}, marker from before delivery keys: {1}")
    @CsvSource({"scm.issue,false", "scm.issue,true", "scm.pull_request_review,false", "scm.pull_request_review,true"})
    void shouldSettleARecheckWhenTheLegacyReaderRecordedTheSummaryReceipt(String kind, boolean releasedMarker) {
        long workspaceId = workspace.getId();
        prepare(false);
        var copyId = children().getFirst().getId();
        if (releasedMarker) {
            // A copy from before delivery keys carries no key, so every started copy of the feedback is the write's.
            // The marker guard lets no update write that form, so the fixture writes the row again as that release did.
            String prepared = Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                    .queryForObject(
                            "SELECT to_jsonb(c)::text FROM comment_placement c WHERE copy_id = ? AND workspace_id = ?",
                            String.class,
                            copyId,
                            workspaceId));
            PostgreSQLTestContainer.ownerJdbc()
                    .update(
                            "DELETE FROM comment_placement WHERE copy_id = ? AND workspace_id = ?",
                            copyId,
                            workspaceId);
            PostgreSQLTestContainer.ownerJdbc().update("""
                    INSERT INTO comment_placement
                    SELECT (jsonb_populate_record(NULL::comment_placement, ?::jsonb || jsonb_build_object(
                        'write_marker', '<!-- released-feedback-marker -->'))).*
                    """, prepared);
        }
        var uncertain = leaveStartedSummaryUncertain();
        store.recheck(workspaceId, feedbackId, developerId);
        var reconciling = claimSend(feedbackId);
        assertThat(reconciling.payload().path("reconciles").asString()).isEqualTo(uncertain.toString());
        // The earlier reader of this kind committed its receipt and stopped before finish.
        transactions.receipt(
                workspaceId,
                feedbackId,
                reconciling,
                List.of(new CopyReceipt(
                        copyId, CopyDisposition.PRESERVED_EXISTING, "issue-comment", null, true, null)));
        expireClaim();
        var item = target.item();
        target = new CommentTarget(
                new CommentTarget.Item(workspaceId, item.itemId(), kind), target.integration(), target.version());

        newSender().send(workspaceId, feedbackId);

        assertThat(resolution(uncertain)).isEqualTo("FOUND");
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(provider.summaryCreates).isZero();
        assertLaneReleased();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "GITHUB"})
    void shouldSettleARecheckWhenTheFeedbackHasARetractedCopyFromAnEarlierWrite(IntegrationKind kind) {
        long workspaceId = workspace.getId();
        var uncertain = leaveRestoredNoteUncertain(kind);
        var first = children();
        provider.physical.put(restoredNote(), "Name the failure in the test.");

        store.recheck(workspaceId, feedbackId, developerId);
        var reconciling = reconcilingOf(uncertain);
        sender.send(workspaceId, feedbackId);

        assertThat(resolution(uncertain)).isEqualTo("FOUND");
        assertThat(jdbc.queryForObject("SELECT state FROM agent_action WHERE id = ?", String.class, reconciling))
                .isEqualTo("DONE");
        assertThat(children())
                .extracting(FeedbackCopy::getState, FeedbackCopy::getExternalRef)
                .containsExactly(
                        tuple(FeedbackCopyState.POSTED, first.get(0).getExternalRef()),
                        tuple(FeedbackCopyState.RETRACTED, first.get(1).getExternalRef()),
                        tuple(FeedbackCopyState.POSTED, restoredNote().toString()));
        assertLaneReleased();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITLAB", "GITHUB"})
    void shouldRecordTheWriteAbsentWhenItsOwnNoteIsAbsentBesideAnEarlierWritesReceipts(IntegrationKind kind) {
        long workspaceId = workspace.getId();
        var uncertain = leaveRestoredNoteUncertain(kind);
        // The restored note never reached the provider, and its write was sent before the settle window.
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET write_sent_at = now() - interval '2 hours' WHERE workspace_id = ? AND copy_id = ?",
                        workspaceId,
                        restoredNote());

        store.recheck(workspaceId, feedbackId, developerId);
        var reconciling = reconcilingOf(uncertain);
        sender.send(workspaceId, feedbackId);

        // The summary and the retracted note keep the earlier write's receipts, which prove nothing about this one.
        assertThat(resolution(uncertain)).isEqualTo("ABSENT");
        assertThat(jdbc.queryForObject("SELECT state FROM agent_action WHERE id = ?", String.class, reconciling))
                .isEqualTo("DONE");
        assertThat(copies.findById(restoredNote()).orElseThrow()).satisfies(note -> {
            assertThat(note.getExternalRef()).isNull();
            assertThat(note.getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
        });
        assertLaneReleased();
    }

    @Test
    void shouldHoldTheLaneWhileTheWritesOwnNoteIsUnknownBesideAnEarlierWritesReceipts() {
        long workspaceId = workspace.getId();
        var uncertain = leaveRestoredNoteUncertain(IntegrationKind.GITHUB);
        // The restored note is not on the provider yet, but its write was sent just now and may still land.
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET write_sent_at = now() WHERE workspace_id = ? AND copy_id = ?",
                        workspaceId,
                        restoredNote());

        store.recheck(workspaceId, feedbackId, developerId);
        sender.send(workspaceId, feedbackId);

        assertThat(resolution(uncertain)).isNull();
        assertThat(copies.findById(restoredNote()).orElseThrow().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
        assertThat(blockedLanes()).isZero();
        queueLaterWrite();
        assertThat(blockedLanes()).isEqualTo(1);
    }

    /**
     * Both notes are withheld from the first post. The first one is then queued in a post with a new key. An earlier
     * release restored the second one while that post waited, with its earlier key, and that post writes both notes.
     */
    @Test
    void shouldHoldTheLaneWhileANoteWithAnEarlierKeyIsUnknown() {
        long workspaceId = workspace.getId();
        prepareTwoNotes();
        var first = children().get(1).getId();
        var second = restoredNote();
        jdbc.update(
                "UPDATE feedback_copy SET stop_reason='ITEM_NOT_VISIBLE' WHERE workspace_id=? AND id IN (?,?)",
                workspaceId,
                first,
                second);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET state = 'WITHHELD'"
                                + " WHERE workspace_id = ? AND copy_id IN (?, ?)",
                        workspaceId,
                        first,
                        second);
        sender.send(workspaceId, feedbackId);
        String plan = "UPDATE comment_placement SET state = 'PLANNED' WHERE workspace_id = ? AND copy_id = ?";
        jdbc.update("UPDATE feedback_copy SET stop_reason=NULL WHERE workspace_id=? AND id=?", workspaceId, first);
        PostgreSQLTestContainer.ownerJdbc().update(plan, workspaceId, first);
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> sendQueue.queue(
                        feedback.lockByIdAndWorkspaceId(feedbackId, workspaceId).orElseThrow(),
                        FeedbackSendAction.POST,
                        FeedbackSendState.PENDING));
        jdbc.update("UPDATE feedback_copy SET stop_reason=NULL WHERE workspace_id=? AND id=?", workspaceId, second);
        PostgreSQLTestContainer.ownerJdbc().update(plan, workspaceId, second);
        var owner = claimSend(feedbackId);
        assertThat(owner.fence()
                        .beginWrite(() ->
                                transactions.fence(workspaceId, feedbackId, owner, List.of(first, second), List.of())))
                .isTrue();
        storeReceipt(owner, first);

        loseLastLease(owner);

        assertThat(resolution(owner.id())).isNull();
        queueLaterWrite();
        assertThat(blockedLanes()).isEqualTo(1);

        provider.physical.put(second, "Name the failure in the test.");
        store.recheck(workspaceId, feedbackId, developerId);
        sender.send(workspaceId, feedbackId);

        assertThat(resolution(owner.id())).isEqualTo("FOUND");
        assertThat(blockedLanes()).isZero();
    }

    /** The second note, which a mark withheld from the first write and its removal restored. */
    private UUID restoredNote() {
        return FeedbackIds.copy(feedbackId, FeedbackCopyKind.LINE_NOTE, 2);
    }

    /** Prepares a feedback with a summary and two notes, and queues its first post. */
    private void prepareTwoNotes() {
        UUID second = restoredNote();
        var base = draft(true);
        var planned = new ArrayList<>(base.copies());
        planned.add(new FeedbackCopyInput(
                second,
                FeedbackCopyKind.LINE_NOTE,
                2,
                "Name the failure in the test.",
                "src/B.java",
                3,
                4,
                CitationSide.NEW,
                second.toString()));
        workflowStore.write(workspace.getId(), reviewId, List.of(copiesOf(base, planned)));
    }

    /** The send that a recheck queued to reconcile {@code uncertain}. */
    private UUID reconcilingOf(UUID uncertain) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM agent_action WHERE workspace_id = ? AND payload->>'reconciles' = ?",
                UUID.class,
                workspace.getId(),
                uncertain.toString()));
    }

    /**
     * Posts the summary and a note on {@code kind}, then retracts that note with its receipt. A second note, withheld
     * from that post, is restored and written at a new generation, and that write ends uncertain. The provider does
     * not have the second note: a caller puts it there.
     */
    private UUID leaveRestoredNoteUncertain(IntegrationKind kind) {
        long workspaceId = workspace.getId();
        provider.kind = kind;
        target = new CommentTarget(
                target.item(),
                new WorkspaceConnectionRef(kind, workspaceId, "https://example.test", 1L),
                target.version());
        sender = newSender();
        UUID withheld = restoredNote();
        prepareTwoNotes();
        // A mark on the second note's result withholds it before the first write.
        UUID marked = negativeResult().getId();
        trace(
                current(),
                Map.of(
                        "SUMMARY:0",
                        supportingResult.getId(),
                        "LINE_NOTE:1",
                        supportingResult.getId(),
                        "LINE_NOTE:2",
                        marked));
        markIncorrect(marked);
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> assertThat(copies.withholdIncorrect(workspaceId, feedbackId))
                        .isOne());
        sender.send(workspaceId, feedbackId);
        var first = children();
        assertThat(first)
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.POSTED, FeedbackCopyState.POSTED, FeedbackCopyState.WITHHELD);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            // A mark on the first note's result retracts it; the copy keeps its receipt.
            assertThat(copies.confirmCorrection(
                            workspaceId, feedbackId, first.get(1).getId(), FeedbackCopyState.RETRACTED.name()))
                    .isOne();
            // The second note's mark is removed: its copy is restored and queued at a new generation.
            jdbc.update(
                    "UPDATE result_mark SET removed_at = now(), removed_by_id = ?,"
                            + " removal_reason = 'The basis is confirmed.' WHERE workspace_id = ? AND result_id = ?",
                    developerId,
                    workspaceId,
                    marked);
            assertThat(copies.restoreUnsent(workspaceId, feedbackId)).isOne();
            sendQueue.queue(
                    feedback.lockByIdAndWorkspaceId(feedbackId, workspaceId).orElseThrow(),
                    FeedbackSendAction.POST,
                    FeedbackSendState.PENDING);
        });
        var owner = claimSend(feedbackId);
        assertThat(owner.fence()
                        .beginWrite(
                                () -> transactions.fence(workspaceId, feedbackId, owner, List.of(withheld), List.of())))
                .isTrue();
        finishSend(feedbackId, owner, true);
        assertThat(resolution(owner.id())).isNull();
        return owner.id();
    }

    @Test
    void shouldSettleARecheckFromAStoredReceiptWhenTheReadNoLongerShowsThatCopy() {
        prepare(true);
        long workspaceId = workspace.getId();
        var uncertain = leaveNoteUncertain();
        var summary = children().getFirst();
        // Someone deleted the posted summary on the provider before the recheck.
        provider.physical.remove(summary.getId());

        store.recheck(workspaceId, feedbackId, developerId);
        sender.send(workspaceId, feedbackId);

        assertThat(resolution(uncertain)).isEqualTo("FOUND");
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(children().getFirst()).satisfies(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED);
            assertThat(copy.getExternalRef()).isEqualTo(summary.getExternalRef());
        });
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertLaneReleased();
    }

    @Test
    void shouldShowTheHeldLaneUntilTheProviderAnswersForTheStartedCopy() {
        prepare(true);
        long workspaceId = workspace.getId();
        var uncertain = leaveNoteUncertain();
        provider.readback = LookupPresence.UNKNOWN;
        store.recheck(workspaceId, feedbackId, developerId);
        sender.send(workspaceId, feedbackId);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
        assertThat(resolution(uncertain)).isNull();

        assertThat(blockedLanes()).isZero();
        queueLaterWrite();
        assertThat(blockedLanes()).isEqualTo(1);

        provider.readback = LookupPresence.FOUND;
        due();
        sender.send(workspaceId, feedbackId);

        assertThat(resolution(uncertain)).isEqualTo("FOUND");
        assertThat(blockedLanes()).isZero();
    }

    /**
     * #6460: the recheck found the note, and its process stopped before it settled the earlier write. An erasure that
     * keeps the developer's account then deletes the feedback.
     */
    @Test
    void shouldReleaseTheWorkWhenAnErasureDeletesTheFeedbackBeforeItsRecheckSettles() {
        long workspaceId = workspace.getId();
        var connection = new Connection(workspaceId, IntegrationKind.GITHUB, new GitHubAppConfig(workspaceId, null));
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        var ended = connections.saveAndFlush(connection).toRef();
        createReviewOn(Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,connection_id,source_tool,kind,source_id,created_at) VALUES (?,?,'GITHUB','scm.pull_request',42,now()) RETURNING id",
                Long.class,
                workspaceId,
                ended.connectionId())));
        workIs(itemId, TARGET);
        prepareDelivery();
        prepare(true);
        var uncertain = leaveNoteUncertain();
        store.recheck(workspaceId, feedbackId, developerId);
        var reconciling = claimSend(feedbackId);
        UUID note = children().get(1).getId();
        transactions.receipt(
                workspaceId,
                feedbackId,
                reconciling,
                List.of(new CopyReceipt(
                        note,
                        CopyDisposition.PRESERVED_EXISTING,
                        note.toString(),
                        "https://example.test/notes/" + note,
                        true,
                        null)));
        var later = queueLaterWrite();
        assertThat(blockedLanes()).isEqualTo(1);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            contextLocks.exclude(List.of(workspaceId));
            resultErasure.erase(ended);
        });

        assertThat(feedback.findById(feedbackId)).isEmpty();
        assertThat(resolution(uncertain)).isEqualTo("ERASED");
        assertThat(blockedLanes()).isZero();
        // The retry of the stopped recheck finds no feedback and ends.
        expireClaim();
        sender.send(workspaceId, feedbackId);
        assertThat(ActionTestSupport.claimLane(jdbc, mapper, workLane(), context))
                .hasValueSatisfying(attempt -> assertThat(attempt.id()).isEqualTo(later));
    }

    @ParameterizedTest(name = "provider answers: {0}")
    @ValueSource(booleans = {true, false})
    void shouldSettleAnEditFromBeforeDeliveryKeysFromEveryStartedCopy(boolean providerAnswers) {
        prepare(true);
        long workspaceId = workspace.getId();
        String lane = workLane();
        // An edit that an earlier release queued has a key that no copy carries.
        jdbc.update(
                "UPDATE agent_action SET state = 'CANCELLED', stop_reason = 'WITHDRAWN', payload = NULL,"
                        + " ended_at = clock_timestamp(), updated_at = clock_timestamp()"
                        + " WHERE workspace_id = ? AND starts_with(idempotency_key, ?) AND state = 'ADMITTED'",
                workspaceId,
                "feedback:" + feedbackId + ":");
        jdbc.update(
                """
                INSERT INTO agent_action (id, workspace_id, kind, operation, lane_key, idempotency_key, delivery_key, state, payload,
                  subject_account_id, max_attempts, next_attempt_at, created_at, updated_at, wanted, seen)
                VALUES (uuidv7(), ?, 'WORK_COMMENT', 'EDIT', ?, ?, 'v0:' || gen_random_uuid(), 'ADMITTED',
                  jsonb_build_object('feedbackId', ?::text), ?, 8, now() - interval '1 second', now(), now(), 'PRESENT', 'NOTHING')
                """,
                workspaceId,
                lane,
                "feedback:" + feedbackId + ":" + UUID.randomUUID() + ":EDIT",
                feedbackId.toString(),
                developerId);
        var uncertain = leaveNoteUncertain();
        assertThat(jdbc.queryForObject("SELECT operation FROM agent_action WHERE id = ?", String.class, uncertain))
                .isEqualTo("EDIT");
        if (!providerAnswers) provider.readback = LookupPresence.UNKNOWN;

        store.recheck(workspaceId, feedbackId, developerId);
        sender.send(workspaceId, feedbackId);

        if (!providerAnswers) {
            assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(resolution(uncertain)).isNull();
            assertThat(blockedLanes()).isZero();
            queueLaterWrite();
            assertThat(blockedLanes()).isEqualTo(1);
            return;
        }
        assertThat(resolution(uncertain)).isEqualTo("FOUND");
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertLaneReleased();
    }

    /** How a send can end uncertain after its write is known, without its own settlement. */
    private enum UnsettledEnd {
        LEASE_LOST_ON_THE_LAST_ATTEMPT(ActionStopReason.LEASE_LOST_AFTER_WRITE),
        LAST_ATTEMPT_FAILED(ActionStopReason.WRITE_UNCONFIRMED),
        RESTORE_CHECK_UNPROVABLE(ActionStopReason.RESTORE_UNPROVEN);

        private final ActionStopReason reason;

        UnsettledEnd(ActionStopReason reason) {
            this.reason = reason;
        }
    }

    @ParameterizedTest
    @EnumSource(UnsettledEnd.class)
    void shouldSettleTheWriteWhenItsSendEndsAfterItsReceiptWasStored(UnsettledEnd end) {
        prepare(false);
        var owner = startSummary();
        storeReceipt(owner, children().getFirst().getId());

        endUncertain(owner, end);

        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(resolution(owner.id())).isEqualTo("FOUND");
        assertLaneReleased();
    }

    @ParameterizedTest
    @EnumSource(UnsettledEnd.class)
    void shouldRecordTheWriteAbsentWhenItsSendEndsAfterItsAbsenceWasProved(UnsettledEnd end) {
        prepare(false);
        var owner = startSummary();
        settledWrites();
        assertThat(transactions.absent(
                        workspace.getId(),
                        feedbackId,
                        owner,
                        children().getFirst().getId(),
                        Instant.now()))
                .isTrue();

        endUncertain(owner, end);

        assertThat(resolution(owner.id())).isEqualTo("ABSENT");
        assertLaneReleased();
    }

    @ParameterizedTest
    @EnumSource(UnsettledEnd.class)
    void shouldHoldTheLaneWhenItsSendEndsBeforeItsWriteIsKnown(UnsettledEnd end) {
        prepare(false);
        var owner = startSummary();

        endUncertain(owner, end);

        assertThat(resolution(owner.id())).isNull();
        queueLaterWrite();
        assertThat(blockedLanes()).isEqualTo(1);
    }

    @Test
    void shouldRemoveACommentWithdrawnBeforeItsSendEndedWithoutASettlement() {
        prepare(false);
        var owner = startSummary();
        storeReceipt(owner, children().getFirst().getId());
        withdraw();

        endUncertain(owner, UnsettledEnd.LEASE_LOST_ON_THE_LAST_ATTEMPT);
        sender.send(workspace.getId(), feedbackId);

        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
    }

    @Test
    void shouldSettleTheEarlierWriteWhenItsRecheckEndsAfterItsReceiptWasStored() {
        prepare(true);
        var uncertain = leaveNoteUncertain();
        store.recheck(workspace.getId(), feedbackId, developerId);
        var reconciling = claimSend(feedbackId);
        storeReceipt(reconciling, children().get(1).getId());

        loseLastLease(reconciling);

        assertThat(resolution(uncertain)).isEqualTo("FOUND");
        assertLaneReleased();
    }

    /** Claims the feedback's send and starts the write of its summary, as a process that then stops would. */
    private ActionAttempt startSummary() {
        var owner = claimSend(feedbackId);
        var summary = children().getFirst().getId();
        assertThat(owner.fence()
                        .beginWrite(() -> transactions.fencePackage(
                                workspace.getId(), feedbackId, owner, List.of(summary), List.of())))
                .isTrue();
        return owner;
    }

    private void storeReceipt(ActionAttempt owner, UUID copyId) {
        provider.physical.put(copyId, "Posted before the send stopped.");
        transactions.receipt(
                workspace.getId(),
                feedbackId,
                owner,
                List.of(new CopyReceipt(
                        copyId,
                        CopyDisposition.POSTED,
                        copyId.toString(),
                        "https://example.test/comments/" + copyId,
                        true,
                        null)));
    }

    private void endUncertain(ActionAttempt owner, UnsettledEnd end) {
        switch (end) {
            case LEASE_LOST_ON_THE_LAST_ATTEMPT -> loseLastLease(owner);
            case LAST_ATTEMPT_FAILED -> {
                jdbc.update("UPDATE agent_action SET attempts = max_attempts WHERE id = ?", owner.id());
                ActionTestSupport.record(context, owner, new ActionResult.Reread(Duration.ofSeconds(30)));
            }
            case RESTORE_CHECK_UNPROVABLE -> {
                expireClaim();
                UUID token = UUID.randomUUID();
                holdForRestoreCheck(owner, token);
                assertThat(ActionTestSupport.recordRestoreDecision(
                                context, owner, token, new CheckResult.Unprovable("TARGET_UNREADABLE")))
                        .isTrue();
            }
        }
        assertThat(jdbc.queryForMap("SELECT state, stop_reason FROM agent_action WHERE id = ?", owner.id()))
                .containsEntry("state", "UNCERTAIN")
                .containsEntry("stop_reason", end.reason.name());
    }

    /** A restore check with this token runs for the send. */
    private void holdForRestoreCheck(ActionAttempt owner, UUID token) {
        jdbc.update("""
            UPDATE agent_action
               SET restore_barrier_at = clock_timestamp(), restore_outcome = 'PENDING',
                   check_token = ?, check_leased_until = clock_timestamp() + interval '1 minute'
             WHERE id = ?
            """, token, owner.id());
    }

    /** The send's process stops on its last attempt, and the reaper ends the send. */
    private void loseLastLease(ActionAttempt owner) {
        jdbc.update("UPDATE agent_action SET attempts = max_attempts WHERE id = ?", owner.id());
        expireClaim();
        ActionTestSupport.endStale(context, owner.id());
    }

    /** Queues another feedback's copy write on this work's lane, which an unresolved write holds. */
    private UUID queueLaterWrite() {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager)
                .execute(status -> actions.enqueue(ActionRequest.keyedByIdempotency(
                        FeedbackSendAdapter.KIND,
                        workspace.getId(),
                        workLane(),
                        "feedback:" + UUID.randomUUID() + ":later:POST",
                        mapper.createObjectNode().put("copyLane", "later"),
                        new ActionRequest.Options(
                                developerId,
                                8,
                                null,
                                null,
                                new RestoreScope.Target(TARGET, AT),
                                FeedbackSendAction.POST)))));
    }

    /** A later copy write on this work's lane runs: no unresolved write holds the lane. */
    private void assertLaneReleased() {
        var later = queueLaterWrite();
        assertThat(ActionTestSupport.claimLane(jdbc, mapper, workLane(), context))
                .hasValueSatisfying(attempt -> assertThat(attempt.id()).isEqualTo(later));
    }

    /** The lane of every copy write on this work. */
    private String workLane() {
        return "work-target:" + workspace.getId() + ":" + TARGET;
    }

    /** The work lanes that the operator's alert counts as held, as the backlog sampler publishes them. */
    private double blockedLanes() {
        context.getBean(ActionBacklogSampler.class).sample();
        return context.getBean(MeterRegistry.class)
                .get(CoreMetrics.ACTION_WORK_COPY_BLOCKED_LANES)
                .gauge()
                .value();
    }

    private FeedbackDraft copiesOf(FeedbackDraft base, List<FeedbackCopyInput> planned) {
        return new FeedbackDraft(
                base.id(),
                base.workspaceId(),
                base.reviewId(),
                base.itemId(),
                base.developerId(),
                base.destination(),
                base.state(),
                base.stopReason(),
                base.body(),
                base.basis(),
                planned,
                base.checks(),
                base.composition(),
                base.page());
    }

    @Test
    void shouldEndAReconcilingSendWhenErasureRemovedItsStartedCopy() {
        long workspaceId = workspace.getId();
        var uncertain = leaveSummaryUncertain();
        var copyId = children().getFirst().getId();
        store.recheck(workspaceId, feedbackId, developerId);
        var reconciling = claimSend(feedbackId);
        assertThat(reconciling.payload().path("reconciles").asString()).isEqualTo(uncertain.toString());
        jdbc.update("DELETE FROM feedback_copy WHERE workspace_id = ? AND id = ?", workspaceId, copyId);

        var result = transactions.finish(workspaceId, feedbackId, reconciling);

        assertThat(result).isEqualTo(new ActionResult.Done(null));
        ActionTestSupport.record(context, reconciling, result);
    }

    @Test
    void shouldKeepThePriorResolutionAbsentWhenARepostFinishesAtANewGeneration() {
        long workspaceId = workspace.getId();
        prepare(false);
        var owner = startSummary();
        var uncertain = owner.id();
        var original = DeliveryKeys.workMarkerOf(
                        Objects.requireNonNull(children().getFirst().getWriteMarker()))
                .orElseThrow();
        // The provider proved that it took nothing, and the send stopped before its end was recorded.
        transactions.receipt(
                workspaceId,
                feedbackId,
                owner,
                List.of(CopyReceipt.notSent(children().getFirst().getId(), CopyNotSentReason.DRAFTS_DISCARDED)));
        endUncertain(owner, UnsettledEnd.LEASE_LOST_ON_THE_LAST_ATTEMPT);
        assertThat(resolution(uncertain)).isEqualTo("ABSENT");
        assertThat(current().getState()).isEqualTo(FeedbackState.FAILED);

        store.retry(workspaceId, feedbackId, developerId);
        sender.send(workspaceId, feedbackId);

        var copy = children().getFirst();
        var repost = DeliveryKeys.workMarkerOf(Objects.requireNonNull(copy.getWriteMarker()))
                .orElseThrow();
        assertThat(repost.gen()).isEqualTo(Objects.requireNonNull(original.gen()) + 1);
        assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED);
        var send = sends.findById(feedbackId).orElseThrow();
        assertThat(send.getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(send.getAttempts()).isOne();
        assertThat(send.getLastError()).isNull();
        assertThat(resolution(uncertain)).isEqualTo("ABSENT");
    }

    private UUID leaveSummaryUncertain() {
        prepare(false);
        return leaveStartedSummaryUncertain();
    }

    private UUID leaveStartedSummaryUncertain() {
        var owner = startSummary();
        finishSend(feedbackId, owner, true);
        return owner.id();
    }

    @Test
    void shouldWithdrawAnotherFeedbackWhileTheTargetHasAnUncertainWrite() {
        prepare(true);
        var uncertainFeedback = feedbackId;
        var uncertain = leaveNoteUncertain();
        developerId = anotherMember("Another author");
        var other = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        // The fake provider reads a posted summary's receipt as its copy id.
        var posted = summary(
                other,
                FeedbackCopyState.POSTED,
                null,
                FeedbackIds.copy(other.getId(), FeedbackCopyKind.SUMMARY, 0).toString());
        provider.physical.put(posted.getId(), "Previously posted");
        feedbackId = other.getId();

        withdraw();
        sender.send(workspace.getId(), feedbackId);

        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(resolution(uncertain)).isNull();
        assertThat(sends.findById(uncertainFeedback).orElseThrow().getLastError())
                .isEqualTo("Provider visibility is unknown.");
    }

    @Test
    void shouldSendPlannedSiblingsOnlyAfterTheRecheckHasSettled() {
        prepare(true);
        var owner = claimSend(feedbackId);
        var summary = children().getFirst();
        assertThat(owner.fence()
                        .beginWrite(() -> transactions.fence(
                                workspace.getId(), feedbackId, owner, List.of(summary.getId()), List.of())))
                .isTrue();
        provider.physical.put(summary.getId(), current().getBody());
        finishSend(feedbackId, owner, true);

        store.recheck(workspace.getId(), feedbackId, developerId);
        sender.send(workspace.getId(), feedbackId);
        assertThat(children())
                .extracting(FeedbackCopy::getState)
                .containsExactly(FeedbackCopyState.POSTED, FeedbackCopyState.PLANNED);
        assertThat(provider.noteCreates).isZero();

        sender.send(workspace.getId(), feedbackId);

        assertThat(children()).extracting(FeedbackCopy::getState).containsOnly(FeedbackCopyState.POSTED);
        assertThat(provider.noteCreates).isOne();
        assertThat(provider.summaryCreates).isZero();
    }

    private UUID leaveNoteUncertain() {
        long workspaceId = workspace.getId();
        var owner = claimSend(feedbackId);
        var summary = children().getFirst();
        var note = children().get(1);
        // A send fences its action together with its copies, as FirstWrite does.
        assertThat(owner.fence()
                        .beginWrite(() -> transactions.fence(
                                workspaceId, feedbackId, owner, List.of(summary.getId(), note.getId()), List.of())))
                .isTrue();
        provider.physical.put(summary.getId(), current().getBody());
        provider.physical.put(note.getId(), "Cover the failure case.");
        transactions.receipt(
                workspaceId,
                feedbackId,
                owner,
                List.of(new CopyReceipt(
                        summary.getId(),
                        CopyDisposition.POSTED,
                        summary.getId().toString(),
                        "https://example.test/summary",
                        true,
                        null)));
        finishSend(feedbackId, owner, true);
        return owner.id();
    }

    private @Nullable String resolution(UUID actionId) {
        return jdbc.queryForObject(
                "SELECT uncertainty_resolution FROM agent_action WHERE id = ?", String.class, actionId);
    }

    @Test
    void shouldRetryOnTheClaimedLaneWhenTheOldKeyIsRetained() {
        long workspaceId = workspace.getId();
        long claimed = developerId;
        var identity = prepareForAnUnclaimedAuthor();

        provider.summaryFailure = Failure.NOT_TAKEN;
        sender.send(workspaceId, feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.FAILED);
        assertThat(children().getFirst().getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
        String oldKey = Objects.requireNonNull(
                jdbc.queryForObject("""
                    SELECT idempotency_key FROM agent_action WHERE workspace_id = ? AND starts_with(idempotency_key, ?) AND ended_at IS NOT NULL
                    """, String.class, workspaceId, "feedback:" + feedbackId + ":"));

        claimAuthor(claimed, identity);
        assertThat(jdbc.queryForObject(
                        "SELECT subject_account_id FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?"
                                + " AND ended_at IS NOT NULL",
                        Long.class,
                        workspaceId,
                        oldKey))
                .isEqualTo(claimed);

        provider.summaryFailure = Failure.NONE;
        store.retry(workspaceId, feedbackId, claimed);

        String claimedLane = new WorkCopyDelivery(workspaceId, "github:123#31", claimed).lane();
        String newKey = "feedback:" + feedbackId + ":" + claimedLane + ":w1:POST";
        assertThat(oldKey).isNotEqualTo(newKey);
        assertThat(jdbc.queryForList("""
            SELECT idempotency_key FROM agent_action WHERE workspace_id = ? AND starts_with(idempotency_key, ?) AND state = 'ADMITTED'
            """, String.class, workspaceId, "feedback:" + feedbackId + ":"))
                .containsExactly(newKey);
        newSender().send(workspaceId, feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
    }

    @Test
    void shouldRetryAnOldFailedActionAfterTheUpgrade() {
        prepare(false);
        long workspaceId = workspace.getId();
        String oldKey = "feedback:" + feedbackId + ":1:POST";
        jdbc.update(
                "DELETE FROM agent_action WHERE workspace_id = ? AND starts_with(idempotency_key, ?)",
                workspaceId,
                "feedback:" + feedbackId + ":");
        jdbc.update(
                "DELETE FROM work_copy_generation WHERE workspace_id = ? AND account_id = ?", workspaceId, developerId);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET state = 'FAILED', readback = 'ABSENT' WHERE workspace_id = ? AND owner_id"
                                + " = ?",
                        workspaceId,
                        feedbackId);
        jdbc.update("UPDATE feedback SET state = 'FAILED' WHERE workspace_id = ? AND id = ?", workspaceId, feedbackId);
        retainFailedSend(workspaceId, oldKey, "v0:" + oldKey);

        store.retry(workspaceId, feedbackId, developerId);

        String copyLane = new WorkCopyDelivery(workspaceId, "github:123#31", developerId).lane();
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?",
                        String.class,
                        workspaceId,
                        "feedback:" + feedbackId + ":" + copyLane + ":w1:POST"))
                .isEqualTo("ADMITTED");
        newSender().send(workspaceId, feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
    }

    @ParameterizedTest(name = "joins: {0}")
    @ValueSource(ints = {1, 2})
    void shouldReadBackAStartedWriteAfterTheAuthorClaimsTheirAccount(int joins) {
        long claimed = developerId;
        var identity = prepareForAnUnclaimedAuthor();
        provider.summaryFailure = Failure.AFTER_CREATE;
        sender.send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        var sql = """
                SELECT id, state, write_started_at, subject_account_id FROM agent_action
                WHERE workspace_id = ? AND starts_with(idempotency_key, ?)
                """;
        var before = jdbc.queryForMap(sql, workspace.getId(), "feedback:" + feedbackId + ":");
        assertThat(before.get("write_started_at")).isNotNull();

        claimAuthor(claimed, identity);
        if (joins == 2) claimAnotherAccountOfTheAuthor(claimed);

        before.put("subject_account_id", claimed);
        assertThat(jdbc.queryForMap(sql, workspace.getId(), "feedback:" + feedbackId + ":"))
                .isEqualTo(before);
        provider.summaryFailure = Failure.NONE;
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(provider.summaryCreates).isEqualTo(1);
    }

    @Test
    void shouldSendAWaitingCommentOnceAfterTheAuthorClaimsTheirAccount() {
        long claimed = developerId;
        var identity = prepareForAnUnclaimedAuthor();

        claimAuthor(claimed, identity);
        newSender().send(workspace.getId(), feedbackId);

        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(provider.summaryCreates).isEqualTo(1);
    }

    private void retainFailedSend(long workspaceId, String idempotencyKey, String deliveryKey) {
        jdbc.update("""
            INSERT INTO agent_action (id, workspace_id, kind, operation, lane_key, idempotency_key, delivery_key,
                state, attempts, max_attempts, stop_reason, ended_at, created_at, updated_at, next_attempt_at, wanted, seen)
            VALUES (gen_random_uuid(), ?, 'WORK_COMMENT', 'POST', ?, ?, ?, 'FAILED', 1, 3,
                'REJECTED', now(), now(), now(), now(), 'PRESENT', 'NOTHING')
            """, workspaceId, "feedback:" + feedbackId, idempotencyKey, deliveryKey);
    }

    @Test
    void shouldRecoverAnExpiredClaimBeforeAnyFenceWithOneCreate() {
        prepare(false);
        var attempt = transactions.claim(workspace.getId(), feedbackId, claimSend(feedbackId));
        assertThat(attempt).isNotNull();
        assertThat(children().getFirst().getWriteStartedAt()).isNull();
        expireClaim();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
    }

    @Test
    void shouldAskTheProviderNothingAndWithholdTheFeedbackWhileTheWorkspaceIsSuspended() {
        prepare(true);
        workspaceStatus("SUSPENDED");
        sender.send(workspace.getId(), feedbackId);

        verify(gate, never()).syncSources(anyLong(), any());
        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.WORKSPACE_DISABLED);
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);

        workspaceStatus("ACTIVE");
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).as("a resume does not send it").isZero();
    }

    @Test
    void shouldKeepTheFeedbackWhileGitHubSuspendsTheAppAndWriteItOnceAfterwards() {
        prepare(true);
        long github = suspendedByGitHub();

        sender.send(workspace.getId(), feedbackId);

        verify(gate, never()).syncSources(anyLong(), any());
        assertThat(provider.summaryCreates).isZero();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.PENDING);
        assertThat(current().getStopReason()).isNull();

        connectionProblems.report(github, workspace.getId(), ConnectionProblemType.PROVIDER_SUSPENDED, true);
        due();
        newSender().send(workspace.getId(), feedbackId);
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
    }

    @Test
    void shouldWithholdTheFeedbackWhenAnAdminSuspendsTheWorkspaceDuringTheSuspensionByGitHub() {
        prepare(true);
        suspendedByGitHub();
        sender.send(workspace.getId(), feedbackId);
        workspaceStatus("SUSPENDED");
        due();

        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.summaryCreates).isZero();
        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.WORKSPACE_DISABLED);
    }

    /** Only the head of a lane is claimed, so the send behind it does not learn of the suspension itself. */
    @Test
    void shouldPostEachSendOfALaneOnceAfterASuspensionThatOutlastsTheirDeadlines() {
        prepare(false);
        UUID first = feedbackId;
        UUID second = prepareForAnotherAuthor();
        assertThat(executionLane(second)).isEqualTo(executionLane(first)).isEqualTo(workLane());
        expiresIn(first, Duration.ofMinutes(8));
        expiresIn(second, Duration.ofMinutes(8));
        long github = suspendedByGitHub();

        for (int round = 0; round < 10; round++) {
            sender.send(workspace.getId(), first);
            // The next claim comes a minute after the wait of five minutes.
            pass(Duration.ofMinutes(6));
            ActionTestSupport.endStale(context, sendOf(first));
            ActionTestSupport.endStale(context, sendOf(second));
        }

        assertThat(provider.summaryCreates).isZero();
        assertThat(sends.findById(first).orElseThrow().getState()).isEqualTo(FeedbackSendState.PENDING);
        assertThat(sends.findById(second).orElseThrow().getState()).isEqualTo(FeedbackSendState.PENDING);

        connectionProblems.report(github, workspace.getId(), ConnectionProblemType.PROVIDER_SUSPENDED, true);
        newSender().send(workspace.getId(), first);
        assertThat(stateOf(first)).isEqualTo(FeedbackState.DELIVERED);
        assertThat(stateOf(second)).isEqualTo(FeedbackState.READY);
        newSender().send(workspace.getId(), second);
        assertThat(stateOf(second)).isEqualTo(FeedbackState.DELIVERED);
        newSender().send(workspace.getId(), second);
        assertThat(provider.summaryCreates).isEqualTo(2);
    }

    @Test
    void shouldNotReviveASendOfTheLaneThatExpiredBeforeTheSuspension() {
        prepare(false);
        UUID first = feedbackId;
        UUID second = prepareForAnotherAuthor();
        expiresIn(second, Duration.ofSeconds(-1));
        suspendedByGitHub();

        sender.send(workspace.getId(), first);
        ActionTestSupport.endStale(context, sendOf(second));

        assertThat(sends.findById(first).orElseThrow().getState()).isEqualTo(FeedbackSendState.PENDING);
        assertThat(stateOf(second)).isEqualTo(FeedbackState.WITHHELD);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.DEADLINE_PASSED);
    }

    /** Prepares the feedback of another review of the same work for another author, and makes it the current one. */
    private UUID prepareForAnotherAuthor() {
        createReviewOn(itemId);
        developerId = anotherMember("Another author");
        supportingResult = negativeResult();
        feedbackId = FeedbackIds.onWork(workspace.getId(), reviewId, developerId);
        prepare(false);
        return feedbackId;
    }

    private FeedbackState stateOf(UUID id) {
        return feedback.findById(id).orElseThrow().getState();
    }

    private UUID sendOf(UUID id) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM agent_action WHERE workspace_id = ? AND starts_with(idempotency_key, ?)",
                UUID.class,
                workspace.getId(),
                "feedback:" + id + ":"));
    }

    private void expiresIn(UUID id, Duration remaining) {
        jdbc.update(
                "UPDATE agent_action SET expires_at = clock_timestamp() + make_interval(secs => ?) WHERE id = ?",
                remaining.toSeconds(),
                sendOf(id));
    }

    /** Lets this time pass for the sends that wait in the lane of the work. */
    private void pass(Duration time) {
        jdbc.update(
                "UPDATE agent_action SET next_attempt_at = next_attempt_at - make_interval(secs => ?),"
                        + " expires_at = expires_at - make_interval(secs => ?)"
                        + " WHERE lane_key = ? AND state = 'ADMITTED'",
                time.toSeconds(),
                time.toSeconds(),
                workLane());
    }

    private long suspendedByGitHub() {
        var connection =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(workspace.getId(), null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long id = Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        connectionProblems.report(id, workspace.getId(), ConnectionProblemType.PROVIDER_SUSPENDED, false);
        return id;
    }

    @Test
    void shouldWriteNothingWhenTheWorkspaceIsSuspendedAfterTheFirstRead() {
        prepare(true);
        doAnswer(call -> {
                    workspaceStatus("SUSPENDED");
                    return null;
                })
                .when(gate)
                .syncSources(anyLong(), any());
        sender.send(workspace.getId(), feedbackId);

        assertThat(provider.summaryCreates + provider.noteCreates).isZero();
        assertThat(children()).noneMatch(copy -> copy.getWriteStartedAt() != null);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.WORKSPACE_DISABLED);
    }

    @Test
    void shouldRemoveAWithdrawnCopyOnlyAfterTheWorkspaceResumes() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        withdraw();
        workspaceStatus("SUSPENDED");
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.updates).isZero();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.PENDING);

        workspaceStatus("ACTIVE");
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
    }

    @Test
    void shouldStillReadBackAStartedWriteWhileTheWorkspaceIsSuspended() {
        prepare(false);
        provider.summaryFailure = Failure.AFTER_CREATE;
        sender.send(workspace.getId(), feedbackId);
        workspaceStatus("SUSPENDED");
        doThrow(new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "SCM credentials are unavailable"))
                .when(gate)
                .syncSources(anyLong(), any());
        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
    }

    /** The readback can prove absence only an hour after the write. The workspace is suspended during that hour. */
    @Test
    void shouldProveAWriteAbsentWhenTheWorkspaceIsSuspendedWhileItCanStillArrive() {
        prepare(false);
        provider.summaryFailure = Failure.BEFORE_CREATE;
        sender.send(workspace.getId(), feedbackId);
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().getFirst().getState())
                .as("the write can still arrive")
                .isEqualTo(FeedbackCopyState.WRITE_STARTED);
        workspaceStatus("SUSPENDED");

        settledWrites();
        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(children().getFirst().getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
        assertThat(provider.summaryCreates)
                .as("only the request of the active workspace")
                .isEqualTo(1);
    }

    private void workspaceStatus(String status) {
        jdbc.update("UPDATE workspace SET status = ? WHERE id = ?", status, workspace.getId());
    }

    @Test
    void shouldReadBackACrashAfterTheFenceBeforeAnyProviderCall() {
        prepare(false);
        var owner = claimSend(feedbackId);
        var attempt = transactions.claim(workspace.getId(), feedbackId, owner);
        assertThat(attempt).isNotNull();
        var copyId = children().getFirst().getId();
        assertThat(transactions.fencePackage(workspace.getId(), feedbackId, owner, List.of(copyId), List.of()))
                .isTrue();
        var firstFence = children().getFirst().getWriteStartedAt();
        expireClaim();
        settledWrites();
        newSender().send(workspace.getId(), feedbackId);
        // Nobody recorded that the provider was never called, so the write counts as one that may have reached it.
        assertThat(provider.summaryCreates).isZero();
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(children().getFirst().getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
        assertThat(children().getFirst().getWriteStartedAt()).isEqualTo(firstFence);
    }

    @Test
    void shouldSettleAnUnknownPostBeforeOpeningItsWithdrawalCorrection() {
        prepare(false);
        provider.summaryFailure = Failure.AFTER_CREATE;
        sender.send(workspace.getId(), feedbackId);
        withdraw();
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.POST);
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(sends.findById(feedbackId).orElseThrow().getAction()).isEqualTo(FeedbackSendAction.RETRACT);
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.updates).isEqualTo(1);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(current().getDeliveredAt()).isNotNull();
    }

    @Test
    void shouldOnlyReadBackAnUnknownCopyAndWithholdUnrequestedSiblingsDuringRecovery() {
        prepare(true);
        var owner = claimSend(feedbackId);
        transactions.claim(workspace.getId(), feedbackId, owner);
        var summary = children().getFirst();
        transactions.fence(workspace.getId(), feedbackId, owner, List.of(summary.getId()), List.of());
        provider.physical.put(summary.getId(), current().getBody());
        expireClaim();
        recovery().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WITHHELD);
        assertThat(children().get(1).getWriteStartedAt()).isNull();
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
    }

    @Test
    void shouldNeverCreateAConfirmedCopyWhenRecoveryRunsAfterMigration() {
        seedHistoricalCopy(true);
        var original = children().getFirst();
        recovery().send(workspace.getId(), feedbackId);
        recovery().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
        assertThat(children().getFirst().getExternalRef()).isEqualTo(original.getExternalRef());
        assertThat(children().getFirst().getWriteMarker()).isEqualTo("<!-- released-feedback-marker -->");
        assertThat(current().getDeliveredAt()).isEqualTo(AT);
    }

    @Test
    void shouldReconcileAnUnknownCopyBeforeAnyCreate() {
        seedHistoricalCopy(false);
        recovery().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.lastSummaryLookupMarker).isEqualTo("<!-- released-feedback-marker -->");
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(children().getFirst().getWriteStartedAt()).isEqualTo(AT);
        assertThat(children().getFirst().getWriteKey()).isEqualTo("released-write-key");
    }

    @Test
    void shouldEndAnEarlierCorrectionReversalWithoutWritingToTheProvider() {
        seedHistoricalCopy(true);
        var copy = children().getFirst();
        copies.confirmCorrection(workspace.getId(), feedbackId, copy.getId(), FeedbackCopyState.RETRACTED.name());
        provider.physical.put(copy.getId(), "This feedback was withdrawn.");
        queueSend(feedbackId, FeedbackSendAction.RETRACT);
        recovery().send(workspace.getId(), feedbackId);
        recovery().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.updates).isZero();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(provider.physical.get(copy.getId())).isEqualTo("This feedback was withdrawn.");
        assertThat(children().getFirst().getExternalRef()).isEqualTo(copy.getExternalRef());
        assertThat(children().getFirst().getPostedAt()).isEqualTo(AT);
    }

    /** The executor's next run of this feedback's lane. */
    private Sender recovery() {
        return newSender();
    }

    private void seedHistoricalCopy(boolean confirmed) {
        prepare(false);
        var copy = children().getFirst();
        // A copy from before the upgrade got its marker when it was inserted. The fence guard never lets an update
        // change a marker after a write starts, so the fixture writes the row again as the earlier release wrote it.
        String prepared = Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT to_jsonb(c)::text FROM comment_placement c WHERE copy_id = ? AND workspace_id = ?",
                        String.class,
                        copy.getId(),
                        workspace.getId()));
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "DELETE FROM comment_placement WHERE copy_id = ? AND workspace_id = ?",
                        copy.getId(),
                        workspace.getId());
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                INSERT INTO comment_placement
                SELECT (jsonb_populate_record(NULL::comment_placement, ?::jsonb || jsonb_build_object(
                    'write_key', 'released-write-key', 'write_marker', '<!-- released-feedback-marker -->',
                    'write_started_at', ?::timestamptz, 'state', ?::text, 'external_ref', ?::text,
                    'posted_at', ?::timestamptz))).*
                """,
                        prepared,
                        Timestamp.from(AT),
                        confirmed ? "POSTED" : "WRITE_STARTED",
                        confirmed ? copy.getId().toString() : null,
                        confirmed ? Timestamp.from(AT) : null);
        jdbc.update(
                "UPDATE feedback SET state=?,stop_reason=?,delivered_at=? WHERE id=? AND" + " workspace_id=?",
                confirmed ? "DELIVERED" : "UNCONFIRMED",
                confirmed ? null : "DELIVERY_UNCONFIRMED",
                confirmed ? Timestamp.from(AT) : null,
                feedbackId,
                workspace.getId());
        if (!confirmed) queueSend(feedbackId, FeedbackSendAction.POST);
        provider.physical.put(copy.getId(), current().getBody());
    }

    @Test
    void shouldRecoverTheOriginalCopyAfterTheProviderCreatedItButItsResponseWasLost() {
        prepare(false);
        provider.summaryFailure = Failure.AFTER_CREATE;
        sender.send(workspace.getId(), feedbackId);
        var fence = children().getFirst().getWriteStartedAt();
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(provider.physical).containsKey(children().getFirst().getId());
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(children().getFirst().getWriteStartedAt()).isEqualTo(fence);
    }

    @Test
    void shouldRequireAnExplicitRetryWhenTheProviderNeverTookTheWrite() {
        prepare(false);
        provider.summaryFailure = Failure.NOT_TAKEN;
        sender.send(workspace.getId(), feedbackId);
        provider.summaryFailure = Failure.NONE;
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).as("nothing sends it by itself").isZero();
        assertThat(current().getState()).isEqualTo(FeedbackState.FAILED);
        assertThat(children()).singleElement().satisfies(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.FAILED);
            assertThat(copy.getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
            assertThat(copy.getWriteStartedAt()).isNull();
            assertThat(copy.getWriteSentAt()).isNull();
        });

        store.retry(workspace.getId(), feedbackId, developerId);
        newSender().send(workspace.getId(), feedbackId);

        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(children().getFirst().getWriteStartedAt()).isNotNull();
    }

    /** The comment can have been on the work, and a person can have deleted it, so a second post would repeat it. */
    @Test
    void shouldNeverPostACommentAgainThatAReadDidNotFind() {
        prepare(false);
        leaveSummaryThatNoReadFound();

        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.DELIVERY_UNCONFIRMED);
        assertThat(children()).singleElement().satisfies(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.FAILED);
            assertThat(copy.getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
            assertThat(copy.getWriteStartedAt()).isNotNull();
        });
        assertThatThrownBy(() -> store.retry(workspace.getId(), feedbackId, developerId))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> store.recheck(workspace.getId(), feedbackId, developerId))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(provider.summaryCreates).isEqualTo(1);
    }

    /**
     * The previous release let an admin retry such a comment. That retry can wait while the upgrade runs. Its new send
     * may still give the copy a marker, and then the copy's write is refused.
     */
    @Test
    void shouldEndARetryThatThePreviousReleaseQueuedForACommentThatNoReadFound() {
        prepare(false);
        leaveSummaryThatNoReadFound();
        var before = children().getFirst();
        retryAsThePreviousReleaseDid();
        sendQueue.queue(current(), FeedbackSendAction.POST, FeedbackSendState.PENDING);
        assertThat(children().getFirst().getWriteMarker()).isNotEqualTo(before.getWriteMarker());

        newSender().send(workspace.getId(), feedbackId);

        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(children()).singleElement().satisfies(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.FAILED);
            assertThat(copy.getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
            assertThat(copy.getWriteStartedAt()).isEqualTo(before.getWriteStartedAt());
        });
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
    }

    /** PostgreSQL refuses it too, so no later statement can let a comment be posted twice. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "write_started_at = NULL",
                "write_started_at = NULL, state = 'PLANNED'",
                "write_started_at = now(), state = 'PLANNED'"
            })
    void shouldRefuseToTakeTheFenceOffACopyThatNoReadFound(String change) {
        prepare(false);
        leaveSummaryThatNoReadFound();

        assertThatThrownBy(() -> PostgreSQLTestContainer.ownerJdbc()
                        .update(
                                "UPDATE comment_placement SET " + change + " WHERE workspace_id = ? AND owner_id = ?",
                                workspace.getId(),
                                feedbackId))
                .hasMessageContaining("physical write fence is immutable");
    }

    /** Without the proof, a started write may still arrive. */
    @Test
    void shouldRefuseToTakeTheFenceOffAStartedCopyWithoutTheProofThatNothingWasWritten() {
        prepare(false);
        startSummary();

        assertThatThrownBy(() -> PostgreSQLTestContainer.ownerJdbc()
                        .update(
                                "UPDATE comment_placement SET write_started_at = NULL, state = 'FAILED'"
                                        + " WHERE workspace_id = ? AND owner_id = ?",
                                workspace.getId(),
                                feedbackId))
                .hasMessageContaining("physical write fence is immutable");
    }

    @Test
    void shouldKeepUnknownVisibilityAfterTheBoundedReadbackBudgetWithoutAnotherPost() {
        prepare(false);
        provider.summaryFailure = Failure.AFTER_CREATE;
        sender.send(workspace.getId(), feedbackId);
        provider.readback = LookupPresence.UNKNOWN;
        for (int attempt = 0; attempt < 8; attempt++) {
            due();
            newSender().send(workspace.getId(), feedbackId);
        }
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThatThrownBy(() -> store.retry(workspace.getId(), feedbackId, developerId))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void shouldRetryAWithdrawalWithoutAnotherDecisionWhenTheProviderDidNotAcknowledgeARemoval() {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        store.respond(
                workspace.getId(),
                feedbackId,
                developerId,
                FeedbackResolution.ADDRESSED,
                FeedbackUsefulness.HELPFUL,
                null);
        var posted = children();
        assertThat(posted).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
        provider.retraction = CopyUpdateKind.TRANSIENT;
        withdraw();
        for (int attempt = 0; attempt < 8; attempt++) {
            due();
            newSender().send(workspace.getId(), feedbackId);
        }
        var stopped = sends.findById(feedbackId).orElseThrow();
        assertThat(stopped.getAction()).isEqualTo(FeedbackSendAction.RETRACT);
        assertThat(stopped.getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(stopped.getLastError()).isEqualTo("Provider visibility is unknown.");
        assertThat(children().get(0).getState()).isEqualTo(FeedbackCopyState.RETRACTED);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(children().get(1).getReadback()).isEqualTo(FeedbackCopyReadback.TRANSIENT);
        long decided = decisionCount();
        provider.retraction = CopyUpdateKind.EDITED;

        store.retry(workspace.getId(), feedbackId, developerId);
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.PENDING);
        due();
        newSender().send(workspace.getId(), feedbackId);

        var settled = sends.findById(feedbackId).orElseThrow();
        assertThat(settled.getAction()).isEqualTo(FeedbackSendAction.RETRACT);
        assertThat(settled.getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(settled.getLastError()).isNull();
        assertThat(settled.getAttempts()).isOne();
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED);
            assertThat(copy.getReadback()).isNull();
        });
        assertThat(children())
                .extracting(FeedbackCopy::getId, FeedbackCopy::getExternalRef, FeedbackCopy::getPostedAt)
                .containsExactlyElementsOf(posted.stream()
                        .map(copy -> tuple(copy.getId(), copy.getExternalRef(), copy.getPostedAt()))
                        .toList());
        assertThat(provider.physical).containsEntry(posted.get(1).getId(), "This feedback was withdrawn.");
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(1);
        assertThat(decisionCount()).isEqualTo(decided);
        assertThat(visibility.withdrawn(workspace.getId(), feedbackId)).isTrue();
        assertThat(responses
                        .findCurrent(workspace.getId(), feedbackId)
                        .orElseThrow()
                        .getResolution())
                .isEqualTo(FeedbackResolution.ADDRESSED);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
    }

    /** Neither copy is reported as removed while the account that wrote it is away, and a retry removes both after. */
    @Test
    void shouldKeepTheCopiesOfAnotherAccountPostedUntilARetryAfterThatAccountIsBack() {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        var onWork = Map.copyOf(provider.physical);
        provider.otherAccount = true;
        withdraw();
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThatTheOtherAccountStoppedTheWithdrawal();

        store.retry(workspace.getId(), feedbackId, developerId);
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThatTheOtherAccountStoppedTheWithdrawal();
        assertThat(provider.physical).isEqualTo(onWork);

        long decided = decisionCount();
        provider.otherAccount = false;
        store.retry(workspace.getId(), feedbackId, developerId);
        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(children()).hasSize(2).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED);
            assertThat(copy.getStopReason()).isNull();
            assertThat(copy.getLastError()).isNull();
        });
        assertThat(decisionCount()).isEqualTo(decided);
    }

    /** A restore put the words back and lost its answer, so the copy reads as retracted while its words are live. */
    @Test
    void shouldRemoveTheWordsOfALostRestoreOnceTheAccountThatWroteThemIsBack() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        withdraw();
        due();
        newSender().send(workspace.getId(), feedbackId);
        UUID copyId = children().getFirst().getId();
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE comment_placement SET readback='TRANSIENT' WHERE copy_id=?", copyId);
        provider.physical.put(copyId, "Add a focused regression test.");
        assertThat(provider.physical).containsEntry(copyId, "Add a focused regression test.");

        provider.otherAccount = true;
        withdraw();
        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.physical).containsEntry(copyId, "Add a focused regression test.");
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(children()).singleElement().satisfies(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED);
            assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT);
            assertThat(copy.getReadback()).isEqualTo(FeedbackCopyReadback.TRANSIENT);
        });

        provider.otherAccount = false;
        store.retry(workspace.getId(), feedbackId, developerId);
        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.physical).containsEntry(copyId, "This feedback was withdrawn.");
        assertThat(children()).singleElement().satisfies(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.RETRACTED);
            assertThat(copy.getStopReason()).isNull();
            assertThat(copy.getReadback()).isNull();
        });
    }

    private void assertThatTheOtherAccountStoppedTheWithdrawal() {
        // The send ended: no attempt of its own can bring the earlier account back.
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(children()).hasSize(2).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED);
            assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT);
            assertThat(copy.getReadback()).isNull();
        });
    }

    @Test
    void shouldRefuseAWithdrawalRetryWhileItsCorrectionIsPendingOrLeased() {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        withdraw();
        assertThatThrownBy(() -> store.retry(workspace.getId(), feedbackId, developerId))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("The withdrawal is still in progress.");
        due();
        assertThat(transactions.claim(workspace.getId(), feedbackId, claimSend(feedbackId)))
                .isNotNull();
        assertThatThrownBy(() -> store.retry(workspace.getId(), feedbackId, developerId))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("The withdrawal is still in progress.");
        var leased = sends.findById(feedbackId).orElseThrow();
        assertThat(leased.getAction()).isEqualTo(FeedbackSendAction.RETRACT);
        assertThat(leased.getState()).isEqualTo(FeedbackSendState.SENDING);
        assertThat(provider.updates).isZero();
    }

    @Test
    void shouldRefuseAWithdrawalRetryWhenTheProviderCannotRemoveThePostedCopy() {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        provider.retraction = CopyUpdateKind.UNSUPPORTED;
        withdraw();
        due();
        newSender().send(workspace.getId(), feedbackId);
        var stopped = sends.findById(feedbackId).orElseThrow();
        assertThat(stopped.getState()).isEqualTo(FeedbackSendState.DONE);
        var note = children().get(1);
        assertThat(note.getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(note.getReadback()).isNull();
        assertThat(note.getLastError()).isEqualTo("This provider cannot correct the posted copy.");
        assertThatThrownBy(() -> store.retry(workspace.getId(), feedbackId, developerId))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("No withdrawn copy can be retried.");
        var after = sends.findById(feedbackId).orElseThrow();
        assertThat(after.getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(after.getAttempts()).isEqualTo(stopped.getAttempts());
    }

    @Test
    void shouldRetractACopyWithdrawnAfterItsSendSettledButBeforeTheSendEnded() {
        prepare(false);
        var owner = claimSend(feedbackId);
        assertThat(transactions.claim(workspace.getId(), feedbackId, owner)).isNotNull();
        var summary = children().getFirst();
        assertThat(transactions.fence(workspace.getId(), feedbackId, owner, List.of(summary.getId()), List.of()))
                .isTrue();
        provider.physical.put(summary.getId(), current().getBody());
        transactions.receipt(
                workspace.getId(),
                feedbackId,
                owner,
                List.of(new CopyReceipt(
                        summary.getId(),
                        CopyDisposition.POSTED,
                        summary.getId().toString(),
                        "https://example.test/comments/" + summary.getId(),
                        true,
                        null)));
        var settled = transactions.finish(workspace.getId(), feedbackId, owner);

        withdraw();
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.SENDING);
        ActionTestSupport.record(context, owner, settled);

        var correction = sends.findById(feedbackId).orElseThrow();
        assertThat(correction.getAction()).isEqualTo(FeedbackSendAction.RETRACT);
        assertThat(correction.getState()).isEqualTo(FeedbackSendState.PENDING);
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.RETRACTED);
    }

    @Test
    void shouldRecheckAnUnknownCopyAfterTheOutboxDeletedItsEndedSend() {
        prepare(false);
        var owner = claimSend(feedbackId);
        assertThat(transactions.claim(workspace.getId(), feedbackId, owner)).isNotNull();
        assertThat(transactions.fence(
                        workspace.getId(),
                        feedbackId,
                        owner,
                        List.of(children().getFirst().getId()),
                        List.of()))
                .isTrue();
        finishSend(feedbackId, owner, true);
        jdbc.update("DELETE FROM agent_action WHERE starts_with(idempotency_key, ?)", "feedback:" + feedbackId + ":");
        assertThat(sends.findById(feedbackId)).isEmpty();

        store.recheck(workspace.getId(), feedbackId, developerId);

        var readback = sends.findById(feedbackId).orElseThrow();
        assertThat(readback.getAction()).isEqualTo(FeedbackSendAction.POST);
        assertThat(readback.getState()).isEqualTo(FeedbackSendState.PENDING);
    }

    /**
     * Nobody can ask for a readback in a suspended workspace, so the erasure that stops for a copy asks for it itself,
     * and only once. When it ends without an answer, a person's erasure can go on; a purge and retention still wait.
     */
    @Test
    void shouldReadBackACopyThatStopsAnErasureOnceAndThenLetOnlyAPersonsErasurePass() {
        prepare(false);
        long workspaceId = workspace.getId();
        var only = List.of(feedbackId);
        provider.summaryFailure = Failure.AFTER_CREATE;
        sender.send(workspaceId, feedbackId);
        provider.readback = LookupPresence.UNKNOWN;
        useUpAttempts();
        assertThat(custody.unansweredWork(workspaceId, only))
                .as("the first send of the copy is no check of the erasure")
                .isEmpty();
        long before = sendsOfFeedback();

        assertThatThrownBy(() -> custody.requireAcknowledged(workspaceId, only))
                .isInstanceOf(PersonDataCopyUnresolved.class);

        assertThat(sendsOfFeedback()).isEqualTo(before + 1);
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.PENDING);
        assertThatThrownBy(() -> custody.requireAcknowledged(workspaceId, only))
                .as("the erasure waits while the readback runs")
                .isInstanceOf(PersonDataCopyUnresolved.class);
        assertThat(sendsOfFeedback())
                .as("a waiting readback is not queued twice")
                .isEqualTo(before + 1);

        useUpAttempts();
        assertThat(provider.summaryCreates).as("a readback writes nothing").isEqualTo(1);
        assertThat(custody.unansweredWork(workspaceId, only)).containsOnlyKeys(feedbackId);
        assertThatCode(() -> custody.requireAcknowledged(workspaceId, only)).doesNotThrowAnyException();
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager)
                        .executeWithoutResult(status -> custody.release(workspaceId, only)))
                .as("nobody decides about the copy in a purge")
                .isInstanceOf(PersonDataCopyUnresolved.class);
        assertThat(sendsOfFeedback())
                .as("a readback that got no answer is not repeated by itself")
                .isEqualTo(before + 1);

        assertThat(recheckAudits())
                .as("the audit trail names nobody who did not ask for the check")
                .isZero();
        store.recheck(workspaceId, feedbackId, developerId);
        assertThat(recheckAudits()).isOne();
        assertThat(custody.unansweredWork(workspaceId, only))
                .as("a new check decides again")
                .isEmpty();
    }

    /** The check needs the connection, so a purge that stops for a copy has ended none. */
    @Test
    void shouldRefuseAPurgeForAnUnresolvedCopyBeforeItsConnectionEnds() {
        prepare(false);
        long workspaceId = workspace.getId();
        provider.summaryFailure = Failure.AFTER_CREATE;
        sender.send(workspaceId, feedbackId);
        provider.readback = LookupPresence.UNKNOWN;
        useUpAttempts();
        var connection = new Connection(workspaceId, IntegrationKind.GITHUB, new GitHubAppConfig(workspaceId, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long connectionId =
                Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        long before = sendsOfFeedback();

        String slug = workspace.getWorkspaceSlug();
        long owner = ownerOf(workspace);
        client.delete()
                .uri("/workspaces/{workspaceSlug}", slug)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + owner))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.title")
                .isEqualTo("Workspace lifecycle violation")
                .jsonPath("$.detail")
                .isEqualTo("Feedback copy " + children().getFirst().getId()
                        + " of feedback " + feedbackId + " in review " + reviewId + " (workspace "
                        + workspaceId
                        + ") has an unresolved provider write."
                        + " Hephaestus checks the work for the comment one time by itself, which can take more than"
                        + " one hour. Try again after that. If the write is still unresolved then, open that"
                        + " feedback and select Check delivery.");

        assertThat(workspaceService.getWorkspaceBySlug(slug).orElseThrow().getDeletionRequestedAt())
                .isNull();
        assertThat(connections.findById(connectionId).orElseThrow().getState()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(sendsOfFeedback()).as("the purge asked for the check").isEqualTo(before + 1);
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.PENDING);
    }

    private enum EndOfASend {
        RESULT,
        LOST_LEASE,
        RESTORE_CHECK,
        RESTORE_SUPPRESSED,
        RESTORE_STOPPED
    }

    /** Each end of a send holds its feedback before its action, and a purge deletes actions last. */
    @ParameterizedTest(name = "{displayName} [{index}] {0}, purge first: {1}")
    @CsvSource({
        "RESULT,true",
        "RESULT,false",
        "LOST_LEASE,true",
        "LOST_LEASE,false",
        "RESTORE_CHECK,true",
        "RESTORE_CHECK,false",
        "RESTORE_SUPPRESSED,true",
        "RESTORE_SUPPRESSED,false",
        "RESTORE_STOPPED,true",
        "RESTORE_STOPPED,false"
    })
    void shouldFinishAPurgeThatMeetsTheEndOfASend(EndOfASend how, boolean purgeFirst) {
        prepare(true);
        var send = claimSend(feedbackId);
        UUID token = UUID.randomUUID();
        if (how != EndOfASend.RESULT) {
            jdbc.update("UPDATE agent_action SET attempts = max_attempts WHERE id = ?", send.id());
            expireClaim();
        }
        if (how != EndOfASend.RESULT && how != EndOfASend.LOST_LEASE) holdForRestoreCheck(send, token);
        Instant heldSince = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if (how == EndOfASend.RESTORE_STOPPED)
            jdbc.update("INSERT INTO restore_barrier (id, held_since) VALUES (1, ?)", Timestamp.from(heldSince));
        long owner = ownerOf(workspace);
        // The purge stops between the feedback and the actions, so an end that held its action would stop it.
        Tx<Boolean> purge = Tx.stopping(
                () -> lifecycle.purgeWorkspace(WorkspaceContext.fromWorkspace(workspace, Set.of(), null), owner),
                "DELETE FROM feedback WHERE workspace_id");
        Tx<Boolean> end = Tx.stopping(
                () -> {
                    switch (how) {
                        case RESULT ->
                            ActionTestSupport.record(
                                    context, send, new ActionResult.Cancelled(ActionStopReason.WITHDRAWN));
                        case LOST_LEASE -> ActionTestSupport.endStale(context, send.id());
                        case RESTORE_CHECK ->
                            ActionTestSupport.recordRestoreDecision(
                                    context, send, token, new CheckResult.Unprovable("TARGET_UNREADABLE"));
                        case RESTORE_SUPPRESSED -> ActionTestSupport.suppress(context, send.id());
                        case RESTORE_STOPPED -> ActionTestSupport.stopCheck(context, send.id(), heldSince);
                    }
                    return true;
                },
                "WITH RECURSIVE family");

        try {
            meetings.meet(purgeFirst ? purge : end, purgeFirst ? end : purge);
        } finally {
            jdbc.update("DELETE FROM restore_barrier WHERE held_since = ?", Timestamp.from(heldSince));
        }
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM comment_placement WHERE workspace_id = ?", Long.class, workspace.getId()))
                .isZero();

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE workspace_id = ?", Long.class, workspace.getId()))
                .isZero();
    }

    private long recheckAudits() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM config_audit_event WHERE workspace_id=? AND entity_type='FEEDBACK_DELIVERY_RECHECK'",
                Long.class,
                workspace.getId()));
    }

    private void useUpAttempts() {
        for (int attempt = 0; attempt < FeedbackSendQueue.MAX_ATTEMPTS; attempt++) {
            due();
            newSender().send(workspace.getId(), feedbackId);
        }
    }

    private long sendsOfFeedback() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM agent_action WHERE starts_with(idempotency_key, ?)",
                Long.class,
                "feedback:" + feedbackId + ":"));
    }

    private long decisionCount() {
        return decisions
                .findByWorkspaceIdAndFeedbackIdOrderByDecidedAtDescIdDesc(workspace.getId(), feedbackId)
                .size();
    }
}
