package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.action.ActionTestSupport;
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
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * A copy on the work that a review's seal sends on its own starts its first write within two hours of the seal, or it
 * is withheld and never posts (#4995). A started write still settles by readback, and a person's send has no deadline.
 */
class CopyDeadlineIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    FeedbackDecisionService decisionService;

    @Autowired
    FeedbackContentDigest digests;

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
        return "feedback:" + feedbackId;
    }
}
