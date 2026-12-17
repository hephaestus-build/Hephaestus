package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.core.settings.spi.SilentModeQuery;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.integration.core.spi.LiveHead;
import de.tum.cit.aet.hephaestus.practices.feedback.decision.FeedbackContentDigest;
import de.tum.cit.aet.hephaestus.practices.feedback.decision.FeedbackDecisionService;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionInput;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.OnWorkCopyDeadline;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * A copy on the work that a review's seal sends on its own starts its first write within two hours of the seal, or it
 * is withheld and never posts (#4995). The first write clears the deadline: a started send settles however long that
 * takes, also after a defer or a retry. A person's send has no deadline.
 */
class CopyDeadlineIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    FeedbackDecisionService decisionService;

    @Autowired
    FeedbackContentDigest digests;

    @Autowired
    FeedbackReadService read;

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "RATE_LIMITED | The provider’s rate limit blocked the head check.",
                "READ_FAILED | Hephaestus could not check the head of the pull or merge request."
            })
    void shouldShowTheHeadCheckCauseWhenTheSendRunsOutOfAttempts(LiveHead head, String detail) {
        prepare(true);
        assertThat(newestExpiry()).isAfter(Instant.now());
        var result = admittedResult();
        assertThat(jdbc.update("UPDATE agent_action SET attempts = max_attempts - 1 WHERE id = ?", newestAction()))
                .isOne();
        provider.head = head;

        sender.send(workspace.getId(), feedbackId);

        assertThat(jdbc.queryForObject(
                        "SELECT stop_reason FROM agent_action WHERE id = ?", String.class, newestAction()))
                .isEqualTo("ATTEMPTS_EXHAUSTED");
        assertThat(current().getState()).isEqualTo(FeedbackState.FAILED);
        assertThat(children()).hasSize(2).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.FAILED);
            assertThat(copy.getWriteStartedAt()).isNull();
            assertThat(copy.getLastError()).isEqualTo(detail);
        });
        assertThat(read.detail(workspace.getId(), feedbackId).copies())
                .hasSize(2)
                .allSatisfy(copy -> {
                    assertThat(copy.state()).isEqualTo(FeedbackCopyState.FAILED);
                    assertThat(copy.lastError()).isEqualTo(detail);
                });
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
        assertThat(admittedResult()).isEqualTo(result);

        store.retry(workspace.getId(), feedbackId, developerId);
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.PLANNED);
            assertThat(copy.getLastError()).isNull();
        });
    }

    @Test
    void shouldReadBackOneWriteWhenTheHeadCheckRecovers() {
        prepare(false);
        provider.head = LiveHead.RATE_LIMITED;
        sender.send(workspace.getId(), feedbackId);
        assertThat(actionState()).isEqualTo("ADMITTED");
        assertThat(children().getFirst().getLastError()).isNotNull();
        assertThat(provider.summaryCreates).isZero();

        provider.head = LiveHead.CURRENT;
        provider.summaryFailure = Failure.AFTER_CREATE;
        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(children().getFirst().getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
        assertThat(provider.summaryCreates).isOne();

        due();
        newSender().send(workspace.getId(), feedbackId);

        var copy = children().getFirst();
        assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(copy.getLastError()).isNull();
        assertThat(provider.lastSummaryLookupMarker)
                .isEqualTo(copy.getWriteMarker())
                .isNotNull();
        assertThat(provider.summaryCreates).isOne();
    }

    @Test
    void shouldWithholdImmediatelyWhenTheProviderHeadHasMoved() {
        prepare(true);
        provider.head = LiveHead.MOVED;

        sender.send(workspace.getId(), feedbackId);

        assertThat(actionState()).isEqualTo("DONE");
        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
            assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.REVIEWED_VERSION_CHANGED);
            assertThat(copy.getLastError()).isNull();
            assertThat(copy.getWriteStartedAt()).isNull();
        });
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
    }

    @Test
    void shouldKeepTheDeadlineReasonWhenAnUnreadableHeadDelaysAnUnstartedSend() {
        prepare(true);
        provider.head = LiveHead.READ_FAILED;
        sender.send(workspace.getId(), feedbackId);
        assertThat(actionState()).isEqualTo("ADMITTED");

        passDeadline();
        ActionTestSupport.endStale(context, newestAction());

        assertWithheldAtTheDeadline();
        assertThat(children())
                .allSatisfy(copy -> assertThat(copy.getLastError()).isNull());
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
    }

    @Test
    void shouldWithholdAnUnstartedCopyAtItsDeadline() {
        sealedAgo(Duration.ofHours(3));
        prepare(false);
        assertThat(jdbc.queryForObject(
                        "SELECT a.expires_at = r.sealed_at + make_interval(secs => ?) FROM agent_action a, review r"
                                + " WHERE a.lane_key = ? AND r.id = ?",
                        Boolean.class,
                        OnWorkCopyDeadline.AFTER_SEAL.toSeconds(),
                        lane(),
                        reviewId))
                .isTrue();

        ActionTestSupport.endStale(context, newestAction());

        assertWithheldAtTheDeadline();
        assertThat(provider.summaryCreates).isZero();
    }

    @Test
    void shouldWithholdACopyForRestoreWhenTheCheckOutlastsItsDeadline() {
        sealedAgo(Duration.ofHours(3));
        prepare(false);
        UUID id = newestAction();
        jdbc.update("""
                UPDATE agent_action SET restore_outcome = 'ABSENT', restore_barrier_at = clock_timestamp()
                 WHERE id = ?
                """, id);

        ActionTestSupport.endStale(context, id);

        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.RESTORE_HELD);
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
            assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.RESTORE_HELD);
        });
        assertThat(provider.summaryCreates).isZero();
    }

    @Test
    void shouldRefuseTheFirstWriteWhenTheDeadlinePassesDuringTheAttempt() {
        prepare(false);
        passDeadline();

        sender.send(workspace.getId(), feedbackId);

        assertThat(provider.summaryCreates).isZero();
        assertThat(children().getFirst().getWriteStartedAt()).isNull();
        expireClaim();
        ActionTestSupport.endStale(context, newestAction());
        assertWithheldAtTheDeadline();
    }

    @Test
    void shouldReadBackAStartedWriteAfterTheDeadline() {
        prepare(false);
        provider.summaryFailure = Failure.AFTER_CREATE;
        sender.send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        assertThat(newestExpiry()).as("the first write cleared the deadline").isNull();
        passDeadline();

        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(current().getStopReason()).isNull();
        assertThat(provider.summaryCreates).isEqualTo(1);
    }

    @Test
    void shouldFinishAStartedPackageAfterTheDeadline() {
        prepare(true);
        provider.beforeNotes = this::passDeadline;

        sender.send(workspace.getId(), feedbackId);

        assertThat(provider.summaryCreates).isEqualTo(1);
        assertThat(provider.noteCreates).isEqualTo(1);
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
    }

    /** Readback waits while a write of the package may still land. The deadline passed meanwhile; the send settles. */
    @Test
    void shouldSettleAStartedPackageThatReadbackDefersPastTheDeadline() {
        prepare(true);
        provider.noteFailure = Failure.BEFORE_CREATE;
        provider.duringWrite = this::passDeadline;
        sender.send(workspace.getId(), feedbackId);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);

        due();
        newSender().send(workspace.getId(), feedbackId);
        assertThat(actionState()).as("readback looks again later").isEqualTo("ADMITTED");
        ActionTestSupport.endStale(context, newestAction());
        settledWrites();
        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(children().get(1).getReadback()).isEqualTo(FeedbackCopyReadback.ABSENT);
        assertThat(children().get(1).getState()).isEqualTo(FeedbackCopyState.FAILED);
        assertSettledWithoutTheDeadline();
    }

    /** Silent Mode defers the readback of a started copy past the deadline; lifting it settles the copy. */
    @Test
    void shouldSettleAStartedCopyThatSilentModeDefersPastTheDeadline() {
        prepare(false);
        provider.summaryFailure = Failure.AFTER_CREATE;
        provider.duringWrite = this::passDeadline;
        sender.send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.UNCONFIRMED);
        var silenced = mock(SilentModeQuery.class);
        when(silenced.isSilentModeEngaged()).thenReturn(true);

        due();
        newSender(provider, silenced).send(workspace.getId(), feedbackId);
        assertThat(actionState()).as("Silent Mode defers the send").isEqualTo("ADMITTED");
        ActionTestSupport.endStale(context, newestAction());
        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(provider.summaryCreates).isEqualTo(1);
        assertSettledWithoutTheDeadline();
    }

    /** A partly posted package waits for an unreadable provider head past the deadline, then posts its other notes. */
    @Test
    void shouldPostTheRestOfAPartlyPostedPackageAfterTheHeadWasUnreadablePastTheDeadline() {
        prepare(true);
        var owner = claimSend(feedbackId);
        assertThat(transactions.claim(workspace.getId(), feedbackId, owner)).isNotNull();
        UUID summary = children().getFirst().getId();
        assertThat(owner.fence()
                        .beginWrite(() -> transactions.fencePackage(
                                workspace.getId(), feedbackId, owner, List.of(summary), List.of())))
                .isTrue();
        passDeadline();
        provider.physical.put(summary, "posted");
        transactions.receipt(
                workspace.getId(),
                feedbackId,
                owner,
                List.of(new CopyReceipt(
                        summary,
                        CopyDisposition.POSTED,
                        summary.toString(),
                        "https://example.test/comments/" + summary,
                        true,
                        null)));
        expireClaim();
        provider.head = LiveHead.READ_FAILED;

        newSender().send(workspace.getId(), feedbackId);
        assertThat(actionState()).as("the send retries the head read").isEqualTo("ADMITTED");
        ActionTestSupport.endStale(context, newestAction());
        provider.head = LiveHead.CURRENT;
        due();
        newSender().send(workspace.getId(), feedbackId);

        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isEqualTo(1);
        assertThat(children()).allSatisfy(copy -> assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED));
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertSettledWithoutTheDeadline();
    }

    @Test
    void shouldPostAnApprovedCopyAfterTheDeadline() {
        when(gate.requiresApproval(any())).thenReturn(true);
        sealedAgo(Duration.ofHours(3));
        prepare(false);
        assertThat(current().getState()).isEqualTo(FeedbackState.AWAITING_APPROVAL);

        decisionService.decide(
                workspace.getId(),
                feedbackId,
                developerId,
                new FeedbackDecisionInput(
                        FeedbackDecisionAction.APPROVE, null, null, digests.current(workspace.getId(), feedbackId)));
        assertThat(newestExpiry()).isNull();
        sender.send(workspace.getId(), feedbackId);

        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(provider.summaryCreates).isEqualTo(1);
    }

    @Test
    void shouldKeepOneSendWhenTheReviewIsPreparedTwice() {
        prepare(false);
        var first = newestAction();

        prepare(false);

        assertThat(newestAction()).isEqualTo(first);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action WHERE lane_key = ?", Long.class, lane()))
                .isOne();
    }

    @Test
    void shouldGiveOnlyTheSealsOwnSendADeadline() {
        sealedAgo(Duration.ofMinutes(30));
        prepare(false);
        assertThat(newestExpiry()).isNotNull();
        sender.send(workspace.getId(), feedbackId);
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);

        withdraw();

        assertThat(jdbc.queryForObject(
                        "SELECT kind FROM agent_action WHERE lane_key = ? ORDER BY id DESC LIMIT 1",
                        String.class,
                        lane()))
                .isEqualTo("RETRACT_FEEDBACK");
        assertThat(newestExpiry()).isNull();
    }

    private void assertWithheldAtTheDeadline() {
        assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.DEADLINE_PASSED);
        assertThat(children()).allSatisfy(copy -> {
            assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
            assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.DEADLINE_PASSED);
            assertThat(copy.getWriteStartedAt()).isNull();
        });
    }

    /** The send ended neither expired nor withheld at the deadline. */
    private void assertSettledWithoutTheDeadline() {
        assertThat(jdbc.queryForObject(
                        "SELECT stop_reason FROM agent_action WHERE id = ?", String.class, newestAction()))
                .isNotEqualTo("EXPIRED");
        assertThat(current().getStopReason()).isNotEqualTo(FeedbackStopReason.DEADLINE_PASSED);
        assertThat(children())
                .allSatisfy(copy -> assertThat(copy.getStopReason()).isNotEqualTo(FeedbackStopReason.DEADLINE_PASSED));
    }

    private String actionState() {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT state FROM agent_action WHERE id = ?", String.class, newestAction()));
    }

    private String admittedResult() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT to_jsonb(r)::text FROM result r WHERE id = ? AND workspace_id = ?",
                String.class,
                supportingResult.getId(),
                workspace.getId()));
    }

    /** Records the review's seal that long ago; a review keeps its first seal. */
    private void sealedAgo(Duration age) {
        assertThat(jdbc.update(
                        "UPDATE review SET sealed_at = now() - make_interval(secs => ?) WHERE id = ? AND sealed_at IS NULL",
                        age.toSeconds(),
                        reviewId))
                .isOne();
    }

    /** Moves the deadline of the feedback's sends into the past. */
    private void passDeadline() {
        jdbc.update(
                "UPDATE agent_action SET expires_at = now() - interval '1 second' WHERE lane_key = ?"
                        + " AND expires_at IS NOT NULL",
                lane());
    }

    private UUID newestAction() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM agent_action WHERE lane_key = ? ORDER BY id DESC LIMIT 1", UUID.class, lane()));
    }

    private @Nullable Instant newestExpiry() {
        Timestamp expiry = jdbc.queryForObject(
                "SELECT expires_at FROM agent_action WHERE lane_key = ? ORDER BY id DESC LIMIT 1",
                Timestamp.class,
                lane());
        return expiry == null ? null : expiry.toInstant();
    }

    private String lane() {
        return executionLane(feedbackId);
    }
}
