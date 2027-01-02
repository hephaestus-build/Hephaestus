package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.OpenBoardFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardSilence;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLog;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLogEvent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLogField;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLogKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.ScheduledStep;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ApprovedBoardReviews;
import de.tum.cit.aet.hephaestus.reviews.review.spi.BoardFeedbackPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Ends the feedback on a board that no shared session decided about in time. For example, the runtime was away. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class BoardFeedbackOverdue {
    private static final MentoringLog LOG = MentoringLog.of(BoardFeedbackOverdue.class);

    /** The session tries again after a failure, so this is longer than a few turns. */
    static final Duration OVERDUE = Duration.ofHours(1);

    private final OwnerScope owners;
    private final Workspaces workspaces;
    private final ApprovedBoardReviews reviews;
    private final OpenBoardFeedback open;
    private final BoardFeedbackPort records;
    private final TransactionTemplate transactions;
    private final Clock clock;

    /** The lock on the review lets one server end a wait, once. */
    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(fixedDelayString = "PT1H")
    @WorkspaceAgnostic("Feedback is overdue by the clock in every workspace; each ends inside its own workspace")
    public void end() {
        var before = clock.instant().minus(OVERDUE);
        for (long workspace : workspaces.allIds()) ScheduledStep.run(LOG, workspace, () -> end(workspace, before));
    }

    private void end(long workspace, Instant before) {
        var overdue = Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofWorkspaceJob(workspace);
            return open.dueSince(workspace, before);
        }));
        for (var review : overdue)
            ScheduledStep.run(
                    LOG,
                    workspace,
                    () -> transactions.executeWithoutResult(_ -> {
                        owners.ofWorkspaceJob(workspace);
                        if (reviews.hold(workspace, review).isEmpty()
                                || open.among(workspace, Set.of(review)).isEmpty()) return;
                        records.withheld(workspace, review, BoardSilence.TIMED_OUT);
                        LOG.warn(
                                MentoringLogEvent.BOARD_FEEDBACK_OVERDUE,
                                MentoringLogField.of(MentoringLogKey.WORKSPACE_ID, workspace),
                                MentoringLogField.of(MentoringLogKey.REVIEW_ID, review));
                    }));
    }
}
