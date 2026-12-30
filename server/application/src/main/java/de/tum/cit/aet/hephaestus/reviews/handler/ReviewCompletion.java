package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.StaleAttemptException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.WithheldItem;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.FailureReason;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Results and retained evidence; the caller supplies the locked attempt and rechecks its authority before writing. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class ReviewCompletion {
    private final ReviewJobOutput output;
    private final ReviewItemRepository items;
    private final ResultRepository results;
    private final ReviewAssignmentStore membership;
    private final ReviewJobAssignments assignments;
    private final ObjectMapper mapper;
    private final ReviewJobRepository jobs;
    private final BoardReviewSeal boardSeal;
    private final ItemDescriptorRegistry descriptors;
    private final OwnerScope owners;

    boolean alreadySaved(ReviewJob job, ReviewAssignmentSnapshot assignment, String digest) {
        var row = items.lockAssignment(
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        assignment.id().practiceId(),
                        assignment.id().itemId())
                .filter(member -> job.getId().equals(member.getJobId()))
                .orElseThrow(StaleAttemptException::new);
        if (row.getState() == ReviewItemState.LISTED) return false;
        var detail = row.getDetail();
        if (detail != null && digest.equals(detail.path("answerDigest").asString())) return true;
        throw new ResponseStatusException(HttpStatus.CONFLICT, "This practice already ended with a different answer.");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public @Nullable String save(
            ReviewJob job,
            ReviewAssignmentSnapshot assignment,
            String digest,
            AnswerAdmission.PracticeEnd end,
            CapturedTextProbe captured) {
        String nonResult = null;
        if (end.failedStepId() != null || end.unrecordedFailure() != null) {
            var failure = end.failedStepId() == null
                    ? Objects.requireNonNull(end.unrecordedFailure())
                    : linkFailure(job, assignment, end.failedStepId());
            var reason = stop(job, assignment, failure);
            membership.fail(job.getWorkspaceId(), assignment.id(), job.getId(), ReviewWithholdings.unmeasured(reason));
            nonResult = mapper.writeValueAsString(mapper.createObjectNode()
                    .put("practiceSlug", assignment.practiceSlug())
                    .put("reason", reason.name()));
        } else {
            output.save(job, end.results(), captured);
        }
        var row = items.lockAssignment(
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        assignment.id().practiceId(),
                        assignment.id().itemId())
                .orElseThrow();
        var detail = row.getDetail() instanceof ObjectNode data ? data.deepCopy() : mapper.createObjectNode();
        row.setDetail(detail.put("answerDigest", digest));
        return nonResult;
    }

    private FailureReason linkFailure(ReviewJob job, ReviewAssignmentSnapshot assignment, UUID stepId) {
        owners.ofWorkspaceJob(job.getWorkspaceId());
        var failure = items.linkFailure(
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        assignment.id().practiceId(),
                        assignment.id().itemId(),
                        assignment.practiceSlug(),
                        new ReviewItemRepository.FailedCall(
                                job.getId(),
                                job.getRunId(),
                                ReviewRunKind.epoch(job.getAttempt()),
                                job.getAttempt(),
                                job.getEvidenceCopyId(),
                                stepId))
                .orElseThrow(() -> new JobDeliveryException("Choose a failed step of this practice."));
        return FailureReason.valueOf(failure);
    }

    private ReviewStopReason stop(ReviewJob job, ReviewAssignmentSnapshot assignment, FailureReason reason) {
        return switch (reason) {
            case NOT_CAPTURED -> ReviewStopReason.READINESS_REFUSED;
            case NO_ACCESS -> {
                var capture = job.getCapture();
                if (capture != null
                        && !capture.path("unreadIssues").isEmpty()
                        && assignment.practice().reads().stream()
                                .anyMatch(read -> descriptors
                                        .require(assignment.item().kind())
                                        .evidence()
                                        .linkedIssueSources()
                                        .contains(read.source()))) yield ReviewStopReason.LINKED_WORK_NOT_ACCESSIBLE;
                yield ReviewStopReason.READINESS_REFUSED;
            }
            case MODEL_FAILED -> ReviewStopReason.MODEL_UNAVAILABLE;
            case TIME -> ReviewStopReason.TIMED_OUT;
            case BUDGET -> ReviewStopReason.BUDGET;
            case LIMIT -> ReviewStopReason.EVIDENCE_TOO_LARGE;
            case WORKFLOW_FAILED -> ReviewStopReason.WORKFLOW_FAILED;
            case INTERRUPTED, PROVIDER_AWAY -> throw new JobDeliveryException("Choose a failed step of this practice.");
        };
    }

    Set<String> earlierProblemPaths(ReviewJob job, ReviewAssignmentSnapshot assignment) {
        return results.earlierProblemPaths(
                job.getWorkspaceId(), assignment.id().itemId(), assignment.id().practiceId());
    }

    CapturedTextProbe answerInputs(ReviewJob job, AnswerAdmission.PracticeEnd answer, boolean hasEarlierPaths) {
        return hasEarlierPaths && answer.failedStepId() == null && answer.unrecordedFailure() == null
                ? output.quoteProbe(job, Objects.requireNonNull(answer.manifest()))
                : CapturedTextProbe.NONE;
    }

    ObjectNode copyCapture(ReviewJob job) {
        var copy = mapper.createObjectNode();
        if (job.getCapture() instanceof ObjectNode capture) copy.setAll(capture);
        return copy;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public BoardReviewSeal.BoardHold holdBoard(long workspaceId, UUID reviewId) {
        return boardSeal.holdBoard(workspaceId, reviewId);
    }

    /**
     * Seals an attempt whose submitted version ended: its open assignments end without a result, nothing of
     * the version is kept, and no producer is handed the review.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void sealEnded(AdmissionIdentity identity, ReviewJob job, String digest) {
        var slugs = assignments.load(job).stream()
                .collect(
                        Collectors.toMap(value -> value.id().practiceId(), value -> value.practiceSlug(), (a, b) -> a));
        var withheld = assignments.withholdEndedVersion(job);
        var capture = copyCapture(job);
        capture.set("admission", mapper.valueToTree(new AdmissionReceipt(List.of(), withheld)));
        capture.set(
                "withheld",
                mapper.valueToTree(withheld.stream()
                        .map(item -> new ResultAdmissionService.Withheld(
                                Objects.requireNonNull(slugs.get(item.practiceId())),
                                Long.toString(item.itemId()),
                                item.reason()))
                        .toList()));
        job.setCapture(capture);
        job.setAdmissionDigest(digest);
        job.setAdmissionAttempt(identity.attempt());
        jobs.saveAndFlush(job);
    }

    public boolean hasSavedResults(ReviewJob job) {
        return membership.hasSavedResults(job.getWorkspaceId(), job.getReviewId(), job.getId());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void failOpen(ReviewJob job, ReviewStopReason reason) {
        var capture = copyCapture(job);
        var nonResults = capture.withArray("nonResults").deepCopy();
        for (var assignment : assignments.open(job)) {
            membership.fail(job.getWorkspaceId(), assignment.id(), job.getId(), ReviewWithholdings.unmeasured(reason));
            nonResults
                    .addObject()
                    .put("practiceSlug", assignment.practiceSlug())
                    .put("reason", reason.name());
        }
        job.setCapture(capture.set("nonResults", nonResults));
    }

    public AdmissionReceipt receipt(ReviewJob job) {
        output.applicability(job);
        var ids = results.ofJob(job.getWorkspaceId(), job.getReviewId(), job.getId(), job.getAttempt()).stream()
                .map(row -> row.getId())
                .toList();
        var withheld = members(job)
                .filter(row -> row.getState() == ReviewItemState.WITHHELD)
                .map(row ->
                        new WithheldItem(row.getPracticeId(), row.getItemId(), Objects.requireNonNull(row.getReason())))
                .toList();
        return new AdmissionReceipt(ids, withheld);
    }

    /** The copies whose words the job kept in results or in a trial report. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Set<UUID> savedCopies(ReviewJob job) {
        return members(job)
                .filter(row -> row.getState() == ReviewItemState.JUDGED || row.getState() == ReviewItemState.TRIED)
                .map(row -> Objects.requireNonNull(
                        row.getEvidenceCopyId(), "A judged or tried review item has no evidence copy."))
                .collect(Collectors.toSet());
    }

    private Stream<ReviewItem> members(ReviewJob job) {
        return items
                .findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(
                        job.getWorkspaceId(), job.getReviewId(), job.getId())
                .stream();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void finishSeal(ReviewJob job, String digest, BoardReviewSeal.BoardHold board) {
        boardSeal.accept(job, digest, board);
        jobs.saveAndFlush(job);
    }
}
