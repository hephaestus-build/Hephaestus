package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.feedback.OpenBoardFeedback;
import de.tum.cit.aet.hephaestus.mentor.review.board.BoardSilence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.workspaces.contract.Workspaces;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Ends the feedback on a board that no work session decided about in time. It never writes a text. */
@Slf4j
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class BoardFeedbackOverdue {
    /** The session tries again after a failure, so this is longer than a few turns. */
    static final Duration OVERDUE = Duration.ofHours(1);

    private final OwnerScope owners;
    private final Workspaces workspaces;
    private final ReviewProducerPin reviews;
    private final OpenBoardFeedback open;
    private final BoardFeedbackPort records;
    private final TransactionTemplate transactions;
    private final Clock clock;

    /** Ends the wait that no session ended in time, for example because the runtime was away. */
    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT1M")
    @SchedulerLock(name = "board-feedback-overdue", lockAtMostFor = "PT5M", lockAtLeastFor = "PT10S")
    @WorkspaceAgnostic("Feedback is overdue by the clock in every workspace; each ends inside its own workspace")
    public void end() {
        var before = clock.instant().minus(OVERDUE);
        for (long workspace : workspaces.allIds()) {
            var overdue = Objects.requireNonNull(transactions.execute(_ -> {
                owners.ofWorkspaceJob(workspace);
                return open.dueSince(workspace, before);
            }));
            for (var review : overdue)
                transactions.executeWithoutResult(_ -> {
                    owners.ofWorkspaceJob(workspace);
                    if (reviews.holdBoardReview(workspace, review).isEmpty()
                            || open.among(workspace, Set.of(review)).isEmpty()) return;
                    records.withheld(workspace, review, BoardSilence.TIMED_OUT);
                    log.atWarn()
                            .addKeyValue("event.name", "mentor.review.board_feedback_failed")
                            .addKeyValue("workspace.id", workspace)
                            .addKeyValue("review.id", review)
                            .addKeyValue("reason", BoardSilence.TIMED_OUT.name())
                            .log("Board feedback ended without a decision of the work session");
                });
        }
    }
}
