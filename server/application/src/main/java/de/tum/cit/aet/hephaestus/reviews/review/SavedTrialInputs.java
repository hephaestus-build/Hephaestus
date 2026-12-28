package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.CaseEvidence;
import de.tum.cit.aet.hephaestus.reviews.context.CaseFiles;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.ReviewSourceNotReadyException;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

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
    private final OwnerScope owners;
    private final ReviewRepository reviews;
    private final CaseRows cases;
    private final CaseAccess access;
    private final CaseFiles files;
    private final CaseEvidence evidence;
    private final ReviewRequestTransactions transactions;
    private final PersonDataCopyRecorder recorder;

    public record Prepared(PreparedEvidence evidence, JsonNode record) {}

    @Transactional(readOnly = true)
    public boolean saved(long workspace, UUID review) {
        return reviews.findByIdAndWorkspaceId(review, workspace)
                .orElseThrow(SavedTrialInputs::ended)
                .isSavedTrial();
    }

    @Transactional(readOnly = true)
    public boolean available(long workspace, UUID review) {
        return currentState(workspace, review) == State.READY;
    }

    /** Check each distinct case once, even when the page compares several versions on the same work. */
    Set<UUID> availableTrials(long workspace, long owner, List<ReviewRepository.HistoryRow> rows) {
        var ids = rows.stream()
                .filter(row -> row.saved() && Objects.equals(owner, row.requestedById()))
                .map(ReviewRepository.HistoryRow::caseId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) return Set.of();
        var available = availableCases(workspace, owner, ids);
        return rows.stream()
                .filter(row -> {
                    var id = row.caseId();
                    var capture = id == null ? null : available.get(id);
                    return capture != null
                            && capture.item() == row.itemId()
                            && capture.version().equals(row.itemVersion());
                })
                .map(ReviewRepository.HistoryRow::reviewId)
                .collect(Collectors.toSet());
    }

    Map<UUID, CaseAccess.Capture> availableCases(long workspace, long owner, List<UUID> ids) {
        return cases.findForTrials(workspace, owner, ids).stream()
                .filter(capture -> stateOf(capture) == State.READY)
                .collect(Collectors.toMap(CaseAccess.Capture::id, capture -> capture));
    }

    public enum State {
        READY,
        PAUSED,
        GONE
    }

    @Transactional(readOnly = true)
    public State state(long workspace, UUID review) {
        return currentState(workspace, review);
    }

    private State currentState(long workspace, UUID review) {
        var row = reviews.findByIdAndWorkspaceId(review, workspace).orElse(null);
        if (row == null) return State.GONE;
        if (!row.isSavedTrial()) return State.READY;
        var state = capture(row).map(this::stateOf).orElse(State.GONE);
        if (state == State.PAUSED
                && row.getStatus() == ReviewStatus.QUEUED
                && !row.getCreatedAt().plus(MAX_PAUSED_AGE).isAfter(clock.instant())) return State.GONE;
        return state;
    }

    private State stateOf(CaseAccess.Capture capture) {
        return switch (access.check(capture, false)) {
            case AVAILABLE -> State.READY;
            case PAUSED -> State.PAUSED;
            case ENDED, DISCUSSION_CHANGED -> State.GONE;
        };
    }

    private Optional<CaseAccess.Capture> capture(Review review) {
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

    private CaseAccess.Capture readable(long workspace, UUID reviewId) {
        return transactions.read(() -> reviews.findByIdAndWorkspaceId(reviewId, workspace)
                .flatMap(this::capture)
                .map(c -> switch (stateOf(c)) {
                    case READY -> c;
                    case PAUSED -> throw new ReviewSourceNotReadyException("Access to this case is paused.");
                    case GONE -> throw ended();
                })
                .orElseThrow(SavedTrialInputs::ended));
    }

    /** Called under beginPersonCapture. Record dependencies before loading any bytes. Rebuild Git outside the transaction. */
    public Prepared prepare(long workspace, UUID reviewId) {
        var capture = readable(workspace, reviewId);
        var deps = capture.dependencies();
        deps.identities().forEach(identity -> {
            if (Boolean.TRUE.equals(identity.madeChange())) recorder.recordChangeMaker(identity);
            else recorder.recordIdentity(identity);
        });
        deps.writers().forEach(recorder::recordWriter);
        deps.repositories().forEach(recorder::recordRepository);
        var saved = transactions.read(() -> {
            owners.ofJob(capture.account());
            return files.read(workspace, capture.account(), capture.id(), capture.digest());
        });
        return new Prepared(evidence.prepare(workspace, saved), saved.source().record());
    }

    private static JobPreparationException ended() {
        return new JobPreparationException(
                JobPreparationException.Reason.REVIEWED_WORK_UNAVAILABLE, "This saved case is no longer available.");
    }
}
