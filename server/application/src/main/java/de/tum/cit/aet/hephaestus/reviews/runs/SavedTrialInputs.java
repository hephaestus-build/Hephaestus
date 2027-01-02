package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.StoredWorkReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourcePeople;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.job.preparation.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.runs.job.preparation.ReviewSourceNotReadyException;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
    private final TrialCases cases;
    private final ReviewItemRepository items;
    private final ReviewItemCustody custody;
    private final List<SourcePeople> sources;
    private final ReviewRequestTransactions transactions;
    private final ProductItemQuery work;
    private final StoredWorkReads stored;

    /** An opt-out can leave a readable thread while erasure of the trial's copy waits. */
    private boolean withholdsCopy(Review trial) {
        long ws = trial.getWorkspaceId();
        return sources.stream()
                .filter(source -> source.itemKinds().contains(trial.getItemKind()))
                .anyMatch(source -> source.withholdsCopy(ws, trial.getCreatedAt(), () -> {
                    var members = items.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(ws, trial.getId());
                    var copies = custody.custodies(ws, members).values();
                    if (copies.isEmpty() && !trial.getStatus().isTerminal()) return Optional.empty();
                    return Optional.of(copies.stream()
                            .flatMap(record -> record.copiedIdentities().stream())
                            .toList());
                }));
    }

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

    private State live(Review review) {
        var kind = new ItemKind(review.getItemKind());
        if (kind.isCapturedWork() || kind.isRepositoryWork()) return State.READY;
        var item = work.find(review.getWorkspaceId(), review.getItemId()).orElse(null);
        if (item == null) return State.GONE;
        if (work.toolPaused(item)) return State.LIVE_PAUSED;
        if (review.getKind() != ReviewKind.TRIAL) return State.READY;
        if (work.refusedForNow(item)) return State.REFUSED;
        return stored.permissions(item)
                        .filter(source -> source.permits(item, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                        .isPresent()
                ? State.READY
                : State.GONE;
    }

    private State currentState(Review row) {
        if (!row.isSavedTrial()) {
            if (row.getKind() == ReviewKind.TRIAL && withholdsCopy(row)) return State.GONE;
            return live(row);
        }
        var state = savedCase(row).map(this::stateOf).orElse(State.GONE);
        if (state == State.PAUSED
                && row.getStatus() == ReviewStatus.QUEUED
                && !row.getCreatedAt().plus(MAX_PAUSED_AGE).isAfter(clock.instant())) return State.GONE;
        return state;
    }

    private State stateOf(TrialCases.Availability availability) {
        return availability.paused() ? State.PAUSED : State.READY;
    }

    private Optional<TrialCases.Availability> savedCase(Review review) {
        var owner = review.getRequestedById();
        var saved = review.getSavedCaseId();
        if (owner == null || saved == null || !review.isSavedTrial()) return Optional.empty();
        var version = review.getItemVersion();
        if (version == null) return Optional.empty();
        return cases.availability(review.getWorkspaceId(), owner, saved, review.getItemId(), version);
    }

    /**
     * Checks that the trial may read its case now. Each attempt asks before it goes on with the copy of an earlier one.
     *
     * @return when the case expires
     * @throws ReviewSourceNotReadyException while access to the case is paused
     */
    public Instant check(long workspace, UUID reviewId) {
        return transactions.read(() -> {
            var available = reviews.findByIdAndWorkspaceId(reviewId, workspace)
                    .flatMap(this::savedCase)
                    .orElseThrow(SavedTrialInputs::ended);
            if (available.paused()) throw new ReviewSourceNotReadyException("Access to this case is paused.");
            return available.expiresAt();
        });
    }

    private static JobPreparationException ended() {
        return new JobPreparationException(
                JobPreparationException.Reason.REVIEWED_WORK_UNAVAILABLE, "This saved case is no longer available.");
    }
}
