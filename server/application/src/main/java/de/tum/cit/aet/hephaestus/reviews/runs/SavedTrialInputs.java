package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.job.preparation.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.runs.job.preparation.ReviewSourceNotReadyException;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The worker reads only the stored owner's work. It has no projection of the note. */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class SavedTrialInputs {
    // Its owner cannot read a paused case, so nobody could cancel the trial. We record when it was requested, not when
    // access paused.
    private static final Duration MAX_PAUSED_AGE = Duration.ofMinutes(15);

    private final Clock clock;
    private final ReviewRepository reviews;
    private final CaseRows cases;
    private final CaseAccess access;
    private final CaseSource source;
    private final CasePeople people;
    private final ReviewRequestTransactions transactions;

    @Transactional(readOnly = true)
    public boolean saved(long workspace, UUID review) {
        return reviews.findByIdAndWorkspaceId(review, workspace)
                .orElseThrow(SavedTrialInputs::ended)
                .isSavedTrial();
    }

    @Transactional(readOnly = true)
    public boolean available(Review review) {
        return currentState(review) == State.READY;
    }

    /** Reports and steps can quote the same copy. An unavailable saved case hides the whole trial. */
    @Transactional(readOnly = true)
    public boolean withholdsLiveCopy(Review review) {
        return review.getKind() == ReviewKind.TRIAL && !review.isSavedTrial() && currentState(review) != State.READY;
    }

    public enum State {
        READY,
        /** A saved case waits for access, with its own deadline. */
        PAUSED,
        LIVE_PAUSED,
        REFUSED,
        GONE
    }

    @Transactional(readOnly = true)
    public State state(long workspace, UUID review) {
        return reviews.findByIdAndWorkspaceId(review, workspace)
                .map(this::currentState)
                .orElse(State.GONE);
    }

    private State currentState(Review row) {
        if (!row.isSavedTrial()) {
            if (row.getKind() == ReviewKind.TRIAL && people.withholdsCopy(row)) return State.GONE;
            return source.live(row);
        }
        var state = savedCase(row).map(this::stateOf).orElse(State.GONE);
        if (state == State.PAUSED
                && row.getStatus() == ReviewStatus.QUEUED
                && !row.getCreatedAt().plus(MAX_PAUSED_AGE).isAfter(clock.instant())) return State.GONE;
        return state;
    }

    private State stateOf(CaseAccess.SavedCase savedCase) {
        return switch (access.check(savedCase, false)) {
            case AVAILABLE -> State.READY;
            case PAUSED -> State.PAUSED;
            case ENDED, DISCUSSION_CHANGED -> State.GONE;
        };
    }

    private Optional<CaseAccess.SavedCase> savedCase(Review review) {
        var owner = review.getRequestedById();
        var saved = review.getSavedCaseId();
        if (owner == null || saved == null || !review.isSavedTrial()) return Optional.empty();
        return cases.findForTrial(review.getWorkspaceId(), owner, saved)
                .filter(c -> c.item() == review.getItemId() && c.version().equals(review.getItemVersion()));
    }

    /**
     * Checks that the trial may read its case now. Each attempt asks before it goes on with the copy of an earlier one.
     *
     * @return when the case expires
     * @throws ReviewSourceNotReadyException while access to the case is paused
     */
    public Instant check(long workspace, UUID reviewId) {
        return readable(workspace, reviewId).expiresAt();
    }

    private CaseAccess.SavedCase readable(long workspace, UUID reviewId) {
        return transactions.read(() -> reviews.findByIdAndWorkspaceId(reviewId, workspace)
                .flatMap(this::savedCase)
                .map(c -> switch (access.check(c, false)) {
                    case AVAILABLE -> c;
                    case PAUSED -> throw new ReviewSourceNotReadyException("Access to this case is paused.");
                    case ENDED, DISCUSSION_CHANGED -> throw ended();
                })
                .orElseThrow(SavedTrialInputs::ended));
    }

    private static JobPreparationException ended() {
        return new JobPreparationException(
                JobPreparationException.Reason.REVIEWED_WORK_UNAVAILABLE, "This saved case is no longer available.");
    }
}
