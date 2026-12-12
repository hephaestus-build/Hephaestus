package de.tum.cit.aet.hephaestus.practices.feedback;

import static de.tum.cit.aet.hephaestus.core.auth.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.core.action.ActionResult;
import de.tum.cit.aet.hephaestus.core.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.LookupPresence;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionInput;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackUsefulness;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class FeedbackSendRecoveryIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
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

    @Test
    void shouldSettleAnIssueRecheckWhenItsLegacyReaderRecordedTheReceipt() {
        long workspaceId = workspace.getId();
        var uncertain = leaveSummaryUncertain();
        var copyId = children().getFirst().getId();
        store.recheck(workspaceId, feedbackId, developerId);
        var reconciling = claimSend(feedbackId);
        assertThat(reconciling.payload().path("reconciles").asString()).isEqualTo(uncertain.toString());
        // The earlier issue reader committed its receipt and stopped before finish.
        transactions.receipt(
                workspaceId,
                feedbackId,
                reconciling,
                List.of(new CopyReceipt(
                        copyId, CopyDisposition.PRESERVED_EXISTING, "issue-comment", null, true, null)));
        expireClaim();
        var item = target.item();
        target = new FeedbackTarget(
                new ItemRef(workspaceId, item.itemId(), new ItemKind("scm.issue"), item.sourceId(), null, null),
                target.integration(),
                target.version());

        newSender().send(workspaceId, feedbackId);

        assertThat(resolution(uncertain)).isEqualTo("FOUND");
        assertThat(sends.findById(feedbackId).orElseThrow().getState()).isEqualTo(FeedbackSendState.DONE);
        assertThat(provider.summaryCreates).isZero();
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

        var result = transactions.finish(workspaceId, feedbackId, reconciling, Map.of());

        assertThat(result).isEqualTo(new ActionResult.Done(null));
        ActionTestSupport.record(context, reconciling, result);
        assertThat(resolution(uncertain)).isNull();
    }

    @Test
    void shouldKeepThePriorResolutionAbsentWhenARepostFinishesAtANewGeneration() {
        long workspaceId = workspace.getId();
        var uncertain = leaveSummaryUncertain();
        var original = DeliveryKeys.workMarkerOf(
                        Objects.requireNonNull(children().getFirst().getWriteMarker()))
                .orElseThrow();

        settledWrites();
        store.recheck(workspaceId, feedbackId, developerId);
        sender.send(workspaceId, feedbackId);
        assertThat(resolution(uncertain)).isEqualTo("ABSENT");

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
        var owner = claimSend(feedbackId);
        var copyId = children().getFirst().getId();
        assertThat(owner.fence()
                        .beginWrite(() -> transactions.fencePackage(
                                workspace.getId(), feedbackId, owner, List.of(copyId), List.of())))
                .isTrue();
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
        var identity = new PersonIdentity(
                Objects.requireNonNull(ensureGitLabProvider().getId()),
                UUID.randomUUID().toString(),
                null);
        long unclaimed = people.ensureHuman(identity, "Unclaimed author");
        jdbc.update(
                "INSERT INTO membership(workspace_id,account_id,role) VALUES (?,?,'MEMBER')", workspaceId, unclaimed);
        developerId = unclaimed;
        supportingResult = negativeResult();
        feedbackId = FeedbackIds.onWork(workspaceId, reviewId, unclaimed);
        prepare(false);

        provider.summaryFailure = Failure.BEFORE_CREATE;
        sender.send(workspaceId, feedbackId);
        settledWrites();
        due();
        newSender().send(workspaceId, feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.FAILED);
        assertThat(children().getFirst().getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
        String oldKey = Objects.requireNonNull(
                jdbc.queryForObject("""
                    SELECT idempotency_key FROM agent_action WHERE workspace_id = ? AND starts_with(idempotency_key, ?) AND ended_at IS NOT NULL
                    """, String.class, workspaceId, "feedback:" + feedbackId + ":"));

        people.absorbUnclaimed(verifiedClaim(claimed, unclaimed, identity));
        assertThat(current().getDeveloperId()).isEqualTo(claimed);
        assertThat(jdbc.queryForList(
                        "SELECT id FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?",
                        UUID.class,
                        workspaceId,
                        oldKey))
                .isEmpty();
        // Keep the original key occupied by a terminal row without an account FK, as earlier writes can be.
        retainFailedSend(workspaceId, oldKey, "v0:" + oldKey);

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
        jdbc.update(
                "UPDATE feedback_copy SET state = 'FAILED', readback = 'ABSENT' WHERE workspace_id = ? AND feedback_id"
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

    private void retainFailedSend(long workspaceId, String idempotencyKey, String deliveryKey) {
        jdbc.update("""
            INSERT INTO agent_action (id, workspace_id, kind, lane_key, idempotency_key, delivery_key,
                state, attempts, max_attempts, stop_reason, ended_at, created_at, updated_at, next_attempt_at)
            VALUES (gen_random_uuid(), ?, 'DELIVER_FEEDBACK', ?, ?, ?, 'FAILED', 1, 3,
                'REJECTED', now(), now(), now(), now())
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
        assertThat(provider.summaryCreates).isZero();
        assertThat(current().getState()).isEqualTo(FeedbackState.FAILED);
        assertThat(children().getFirst().getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
        store.retry(workspace.getId(), feedbackId, developerId);
        newSender().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(children().getFirst().getWriteStartedAt()).isEqualTo(firstFence);
    }

    @Test
    void shouldSettleAnUnknownPostBeforeOpeningItsWithdrawalCorrection() {
        prepare(false);
        provider.summaryFailure = Failure.AFTER_CREATE;
        sender.send(workspace.getId(), feedbackId);
        store.decide(
                workspace.getId(),
                feedbackId,
                developerId,
                new FeedbackDecisionInput(FeedbackDecisionAction.WITHDRAW, null, "Withdraw this guidance.", null));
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
    void shouldNotCreateACommentWhenAProviderCorrectionIsRestored() {
        seedHistoricalCopy(true);
        var copy = children().getFirst();
        copies.confirmCorrection(workspace.getId(), feedbackId, copy.getId(), FeedbackCopyState.RETRACTED.name());
        provider.physical.put(copy.getId(), "This feedback was withdrawn.");
        queueSend(feedbackId, FeedbackSendAction.RETRACT);
        recovery().send(workspace.getId(), feedbackId);
        recovery().send(workspace.getId(), feedbackId);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.updates).isEqualTo(1);
        assertThat(provider.physical.get(copy.getId())).isEqualTo(current().getBody());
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
        String prepared = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT to_jsonb(c)::text FROM feedback_copy c WHERE id = ? AND workspace_id = ?",
                String.class,
                copy.getId(),
                workspace.getId()));
        jdbc.update("DELETE FROM feedback_copy WHERE id = ? AND workspace_id = ?", copy.getId(), workspace.getId());
        jdbc.update(
                """
                INSERT INTO feedback_copy
                SELECT (jsonb_populate_record(NULL::feedback_copy, ?::jsonb || jsonb_build_object(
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
    void shouldRequireAnExplicitRetryAfterReadbackProvesTheCopyAbsent() {
        prepare(false);
        provider.summaryFailure = Failure.BEFORE_CREATE;
        sender.send(workspace.getId(), feedbackId);
        settledWrites();
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.FAILED);
        assertThat(children().getFirst().getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
        assertThat(provider.summaryCreates).isEqualTo(1);
        var fence = children().getFirst().getWriteStartedAt();
        provider.summaryFailure = Failure.NONE;
        store.retry(workspace.getId(), feedbackId, developerId);
        newSender().send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(provider.summaryCreates).isEqualTo(2);
        assertThat(children().getFirst().getWriteStartedAt()).isEqualTo(fence);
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
        provider.retraction = CopyUpdateKind.GONE;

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
        assertThat(provider.physical).doesNotContainKey(posted.get(1).getId());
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
        var settled = transactions.finish(workspace.getId(), feedbackId, owner, Map.of());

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

    private long decisionCount() {
        return decisions
                .findByWorkspaceIdAndFeedbackIdOrderByDecidedAtDescIdDesc(workspace.getId(), feedbackId)
                .size();
    }
}
