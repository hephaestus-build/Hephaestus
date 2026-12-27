package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.EndedVersionAssignments;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentProgress;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFence;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.WithheldItem;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewAssignmentStoreService
        implements ReviewAssignmentStore, ReviewAssignmentProgress, EndedVersionAssignments {
    private final ReviewRepository reviews;
    private final ReviewItemRepository items;
    private final ReviewStagedPayloadRepository payloads;
    private final ReviewPracticeRepository practices;
    private final ReviewInvocationFence fence;
    private final Clock clock;
    private final ReviewRuntimeQuery runtime;
    private final HistoryCustodyQuery custody;
    private final ReuseCandidateQuery reuseCandidates;
    private final ReviewItemCustody custodies;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ReviewFence fence(long workspaceId, UUID reviewId, UUID jobId, int attempt) {
        var review = fence.lock(workspaceId, reviewId, jobId, attempt);
        return new ReviewFence(review.getKind(), review.getCreatedAt());
    }

    @Override
    @Transactional
    public void bind(long workspaceId, UUID reviewId, UUID jobId, List<ReviewAssignmentId> assignments) {
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        if (review.getStatus() != ReviewStatus.QUEUED && review.getStatus() != ReviewStatus.RUNNING)
            throw new IllegalStateException("The review is closed.");
        if (review.isCancelRequested()) throw new IllegalStateException("The review was cancelled.");
        if (assignments.isEmpty() || assignments.stream().distinct().count() != assignments.size())
            throw new IllegalArgumentException("Assignments must be nonempty and distinct.");
        for (var id : assignments.stream()
                .sorted(Comparator.comparingLong(ReviewAssignmentId::practiceId)
                        .thenComparingLong(ReviewAssignmentId::itemId))
                .toList()) {
            if (!id.reviewId().equals(reviewId))
                throw new IllegalArgumentException("The assignment belongs to another review.");
            var item = items.lockAssignment(workspaceId, reviewId, id.practiceId(), id.itemId())
                    .orElseThrow();
            if (item.getState() != ReviewItemState.LISTED
                    || (item.getJobId() != null
                            && !item.getJobId().equals(jobId)
                            && runtime.activeJobIds(workspaceId, reviewId).contains(item.getJobId())))
                throw new IllegalStateException("The assignment already has an invocation.");
            item.setJobId(jobId);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> endedPractices(long workspaceId, UUID reviewId, UUID jobId) {
        return items
                .findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(workspaceId, reviewId, jobId)
                .stream()
                .filter(member -> member.getState() != ReviewItemState.LISTED)
                .map(ReviewItem::getPracticeId)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, Integer> endedPracticeCounts(List<UUID> jobIds) {
        if (jobIds.isEmpty()) return Map.of();
        return items.countEndedPracticesByJob(jobIds).stream()
                .collect(Collectors.toUnmodifiableMap(
                        ReviewItemRepository.EndedPracticeCount::getJobId, row -> Math.toIntExact(row.getCount())));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasStaged(long workspaceId, UUID reviewId, UUID jobId) {
        return items.existsByWorkspaceIdAndReviewIdAndJobIdAndState(
                workspaceId, reviewId, jobId, ReviewItemState.STAGED);
    }

    @Override
    @Transactional
    public Set<Long> capture(
            long workspaceId,
            UUID reviewId,
            UUID jobId,
            int attempt,
            @Nullable UUID copyId,
            List<ReviewCaptureDecision> decisions) {
        var reused = new HashSet<Long>();
        var review = fence.lock(workspaceId, reviewId, jobId, attempt);
        // The copy is not published yet, and no later step writes the custody of a practice that is withheld here.
        var copied = copyId == null
                ? custody.find(workspaceId, List.of(jobId))
                : custody.findDuringCapture(workspaceId, jobId, copyId);
        var assignments = practices.lockAssignments(workspaceId, reviewId).stream()
                .collect(Collectors.toMap(p -> p.getPracticeId(), p -> p));
        if (decisions.stream().map(ReviewCaptureDecision::practiceId).distinct().count() != decisions.size())
            throw new IllegalArgumentException("Record each practice capture once.");
        for (var decision : decisions.stream()
                .sorted(Comparator.comparingLong(ReviewCaptureDecision::practiceId))
                .toList()) {
            var assignment = Objects.requireNonNull(assignments.get(decision.practiceId()));
            if (!decision.facts().isObject()
                    || (decision.reason() != null && decision.reason().length() > 48))
                throw new IllegalArgumentException("Capture facts require a bounded recorded reason.");
            if (decision.status() != ReviewPracticeStatus.READY
                    && decision.status() != ReviewPracticeStatus.WITHHELD
                    && decision.status() != ReviewPracticeStatus.FAILED)
                throw new IllegalArgumentException("Capture records readiness, refusal or failure.");
            var members = items.findByWorkspaceIdAndReviewIdAndPracticeIdAndJobIdOrderByItemIdAsc(
                    workspaceId, reviewId, decision.practiceId(), jobId);
            if (members.isEmpty())
                throw new IllegalArgumentException("The invocation owns no membership for this practice.");
            if (members.stream().anyMatch(m -> m.getState() != ReviewItemState.LISTED))
                throw new IllegalStateException("Capture cannot rewrite terminal membership.");
            if (review.getKind().checksOneItem()) {
                assignment.setCaptureDecision(decision.facts());
                assignment.decideCapture(decision.status(), decision.reason());
            } else if (assignment.getStatus() == ReviewPracticeStatus.QUEUED
                    || assignment.getStatus() == ReviewPracticeStatus.READY) {
                // A scan records capture per file; its practice runs from the first file a server captures.
                assignment.start();
            }
            boolean refused = decision.status() == ReviewPracticeStatus.WITHHELD
                    || decision.status() == ReviewPracticeStatus.FAILED;
            if (refused && (decision.reason() == null || decision.reason().isBlank()))
                throw new IllegalArgumentException("A refused capture requires its reason.");
            for (var member : members) {
                var locked = items.lockAssignment(workspaceId, reviewId, decision.practiceId(), member.getItemId())
                        .orElseThrow();
                var detail = locked.getDetail() == null
                        ? JsonNodeFactory.instance.objectNode()
                        : (ObjectNode) locked.getDetail().deepCopy();
                custodies.record(locked, detail, copied);
                // The pair is the requested scope. Capture and admission can each narrow it independently.
                detail.put("captureStatus", decision.status().name());
                if (review.getKind() == ReviewKind.SCAN) detail.set("captureDecision", decision.facts());
                var reusable = reusable(workspaceId, review, decision, member.getItemId());
                if (reusable.isPresent()) {
                    custodies.record(locked, detail, reusable.orElseThrow().custody());
                    locked.reuse(reusable.orElseThrow().result().getId());
                    assignment.finish();
                    reused.add(decision.practiceId());
                } else if (!refused) locked.setEvidenceCopyId(copyId);
                locked.setDetail(detail);
                if (refused) {
                    locked.withhold(Objects.requireNonNull(decision.reason()));
                    locked.setAttemptedAt(clock.instant());
                }
            }
        }
        return Set.copyOf(reused);
    }

    /**
     * The current result that a requested review keeps: the candidate a scan would reuse, whose own capture read the same
     * sources. Only a person's request asks for this. An opened or ready occasion measures again by decision.
     */
    private Optional<ReuseCandidateQuery.ReusableResult> reusable(
            long workspaceId, Review review, ReviewCaptureDecision decision, long itemId) {
        if (review.getKind() != ReviewKind.ITEM
                || review.getOrigin() != ReviewOrigin.REQUEST
                || decision.status() != ReviewPracticeStatus.READY) return Optional.empty();
        return reuseCandidates.findWithCapture(
                workspaceId, new ReviewAssignmentId(review.getId(), decision.practiceId(), itemId));
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> reusedPractices(long workspaceId, UUID reviewId, UUID jobId) {
        return items
                .findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(workspaceId, reviewId, jobId)
                .stream()
                .filter(member -> member.getState() == ReviewItemState.REUSED)
                .map(ReviewItem::getPracticeId)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    @Transactional
    public void withhold(long workspaceId, ReviewAssignmentId assignment, CandidateRefusal reason, String message) {
        recordWithheld(workspaceId, assignment, reason.wireValue(), message, null);
    }

    @Override
    @Transactional
    public void fail(
            long workspaceId, ReviewAssignmentId assignment, UUID jobId, ReviewStopReason reason, String message) {
        recordWithheld(workspaceId, assignment, reason.name(), message, jobId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<WithheldItem> withholdEndedVersion(long workspaceId, UUID reviewId, UUID jobId, int attempt) {
        fence.lock(workspaceId, reviewId, jobId, attempt);
        var withheld = new ArrayList<WithheldItem>();
        for (var member :
                items.findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(workspaceId, reviewId, jobId)) {
            var locked = items.lockAssignment(workspaceId, reviewId, member.getPracticeId(), member.getItemId())
                    .orElseThrow();
            if (locked.getState() == ReviewItemState.LISTED || locked.getState() == ReviewItemState.STAGED) {
                locked.withhold(
                        ReviewWithholdings.VERSION_UNAVAILABLE,
                        "The submitted version that it reviewed is no longer available.",
                        clock.instant());
                withheld.add(new WithheldItem(
                        locked.getPracticeId(), locked.getItemId(), ReviewWithholdings.VERSION_UNAVAILABLE));
            }
            if (locked.getStagedAttempt() != null) {
                locked.setStagedAttempt(null);
                payloads.write(workspaceId, reviewId, locked.getPracticeId(), locked.getItemId(), null);
            }
        }
        return withheld;
    }

    private void recordWithheld(
            long workspaceId, ReviewAssignmentId id, String reason, String message, @Nullable UUID failedBy) {
        boolean terminalFailure = failedBy != null;
        var review = reviews.lockByIdAndWorkspaceId(id.reviewId(), workspaceId).orElseThrow();
        // The resumed composition of an ended review settles again. That review already recorded its gaps.
        if (terminalFailure && review.getStatus().isTerminal()) return;
        if (review.getStatus().isTerminal() || (!terminalFailure && review.isCancelRequested()))
            throw new IllegalStateException("This review no longer accepts withholding.");
        if (message.length() > MAX_WITHHOLDING_DETAIL)
            throw new IllegalArgumentException(
                    "Use a withholding detail of at most " + MAX_WITHHOLDING_DETAIL + " characters.");
        var listed = items.lockAssignment(workspaceId, id.reviewId(), id.practiceId(), id.itemId());
        // An erased result takes the membership that reused it, and the review still settles.
        if (terminalFailure && listed.isEmpty()) return;
        var member = listed.orElseThrow();
        if (member.getState() != ReviewItemState.LISTED
                && !(terminalFailure && member.getState() == ReviewItemState.STAGED)) return;
        // A practice is staged while its attempt runs (ADR 0063), so the bound invocation may end one as soon as it
        // fails, and after the attempt ends until its processing settles.
        if (failedBy != null
                && (!failedBy.equals(member.getJobId())
                        || !(runtime.activeJobIds(workspaceId, id.reviewId()).contains(failedBy)
                                || runtime.unsettledJobIds(workspaceId, id.reviewId())
                                        .contains(failedBy))))
            throw new IllegalStateException("Only the bound invocation can record an execution failure.");
        member.withhold(reason, message, clock.instant());
        if (member.getStagedAttempt() != null) {
            member.setStagedAttempt(null);
            payloads.write(workspaceId, id.reviewId(), id.practiceId(), id.itemId(), null);
        }
    }
}
