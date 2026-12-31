package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.AcceptedResultAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultAccepted;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompleted;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class ResultNotificationAccess implements AcceptedResultAccess {
    private final ReviewRequestTransactions transactions;
    private final ReviewRepository reviews;
    private final ReviewTargetRepository targets;
    private final RunAuthority authority;
    private final ResultRepository results;
    private final ResultMarkRepository marks;
    private final PinnedEvidence evidence;
    private final FeedbackModeQuery modes;

    @Override
    public Optional<Seal> sealed(ReviewCompleted event) {
        long ws = event.workspaceId();
        return transactions.writeOfWorkspace(
                ws,
                () -> reviews.lockByIdAndWorkspaceId(event.reviewId(), ws)
                        .flatMap(review ->
                                seal(review, targets.findByWorkspaceIdAndReviewIdOrderById(ws, event.reviewId()))));
    }

    static Optional<Seal> seal(Review review, List<ReviewTarget> targets) {
        var revision = review.getItemVersion();
        var completed = review.getCompletedAt();
        var pin = review.getRuntimePin();
        var manifest = review.getRuntimeManifestId();
        if (review.getKind() != ReviewKind.ITEM
                || review.getAudience() != ReviewAudience.PERSONAL
                || review.getOrigin() == ReviewOrigin.BACKFILL
                || review.getOrigin() == ReviewOrigin.TRIAL
                || (review.getStatus() != ReviewStatus.COMPLETE && review.getStatus() != ReviewStatus.PARTIAL)
                || completed == null
                || revision == null
                || pin == null
                || manifest == null
                || !manifest.toString().equals(pin.at("/manifest/id").asString(""))) return Optional.empty();
        if (targets.stream()
                .anyMatch(t -> t.getWorkspaceId() != review.getWorkspaceId()
                        || !t.getReviewId().equals(review.getId())
                        || t.getItemId() != review.getItemId()
                        || t.getClosedAt() == null)) return Optional.empty();
        var accepted = targets.stream()
                .filter(t -> t.getClosure() != null && t.getReason() == null)
                .map(ReviewTarget::getResultId)
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();
        return accepted.isEmpty()
                ? Optional.empty()
                : Optional.of(new Seal(review.getItemId(), revision, completed, accepted));
    }

    static @Nullable Long recipient(Review review, @Nullable Long subject) {
        if (review.getKind() != ReviewKind.ITEM || review.getOrigin() == ReviewOrigin.BACKFILL) return null;
        return switch (review.getAudience()) {
            case PERSONAL -> subject;
            case BOARD -> review.getRequestedById();
            case OPERATIONAL -> null;
        };
    }

    @Override
    public Optional<Receipt> current(ResultAccepted event) {
        long ws = event.workspaceId();
        var run = transactions.writeOfWorkspace(ws, () -> targets.run(ws, event.reviewId(), event.resultId()));
        if (run.isEmpty()) return Optional.empty();
        try {
            return authority.held(ws, run.orElseThrow(), locked -> check(event, locked));
        } catch (IllegalArgumentException refused) {
            if ("denied".equals(refused.getMessage())
                    || "gone".equals(refused.getMessage())
                    || "stale".equals(refused.getMessage())) return Optional.empty();
            throw refused;
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Set<DataHandlingTier> holdBoard(ResultAccepted event) {
        long ws = event.workspaceId();
        var run = targets.run(ws, event.reviewId(), event.resultId()).orElseThrow(SecurityException::new);
        return authority.heldInScope(ws, run, locked -> {
            if (locked.review().getAudience() != ReviewAudience.BOARD
                    || locked.review().getOrigin() != ReviewOrigin.REQUEST
                    || check(event, locked).isEmpty()) throw new SecurityException();
            return Set.copyOf(locked.models());
        });
    }

    private Optional<Receipt> check(ResultAccepted event, RunAuthority.Locked locked) {
        long ws = event.workspaceId();
        var review = locked.review();
        var result = results.findByIdAndWorkspaceId(event.resultId(), ws).orElse(null);
        if (result == null
                || !results.findReplacedIds(ws, new UUID[] {event.resultId()}).isEmpty()
                || !result.getReviewId().equals(review.getId())
                || !Objects.equals(recipient(review, result.getAboutAccountId()), event.accountId())
                || marks.existsByWorkspaceIdAndResultIdAndKindAndRemovedAtIsNull(
                        ws, event.resultId(), ResultMarkKind.INCORRECT)
                || modes.effectiveModes(ws, List.of(result.getPracticeId()))
                                .getOrDefault(result.getPracticeId(), FeedbackMode.OFF)
                        == FeedbackMode.OFF) return Optional.empty();
        var pin = review.getRuntimePin();
        if (pin == null
                || !evidence.permits(
                        locked.binding().access("run", locked.run().getRunId()),
                        review.getId(),
                        locked.run().getRunId(),
                        pin)) return Optional.empty();
        return Optional.of(new Receipt(
                result.getRecordedAt(),
                review.getAudience().name(),
                locked.run().getRunId()));
    }
}
