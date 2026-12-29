package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.StaleAttemptException;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.WithheldItem;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Results and retained evidence; the caller supplies the locked attempt and rechecks its authority before writing. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewCompletion {
    private final ReviewJobOutput output;
    private final ReviewItemRepository items;
    private final ResultRepository results;
    private final ReviewAssignmentStore membership;
    private final ReviewJobAssignments assignments;
    private final AttemptCopyReceipts receipts;
    private final ObjectMapper mapper;
    private final ReviewJobRepository jobs;
    private final FeedbackProducerSelection producers;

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
    public void save(
            ReviewJob job,
            AdmissionIdentity identity,
            ReviewAssignmentSnapshot assignment,
            String digest,
            ResultAdmissionService.PracticeEnd end) {
        var copy = receipts.completeReceipt(identity).orElseThrow(StaleAttemptException::new);
        if (!receipts.holdVouchingReceipt(identity, copy)) throw new StaleAttemptException();
        var capture = (ObjectNode) Objects.requireNonNull(job.getCapture()).deepCopy();
        if (end.failure() != null) {
            membership.fail(
                    job.getWorkspaceId(),
                    assignment.id(),
                    job.getId(),
                    ReviewWithholdings.unmeasured(end.failure()),
                    ReviewJobOutput.detail(Objects.requireNonNull(end.message())));
            capture.withArray("nonResults")
                    .addObject()
                    .put("practiceSlug", assignment.practiceSlug())
                    .put("reason", end.failure().name());
        } else {
            var receipt = output.save(job, end.results());
            if (!receipt.withheldItems().isEmpty()) throw new StaleAttemptException();
        }
        var row = items.lockAssignment(
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        assignment.id().practiceId(),
                        assignment.id().itemId())
                .orElseThrow();
        var detail = row.getDetail() instanceof ObjectNode data ? data.deepCopy() : mapper.createObjectNode();
        row.setDetail(detail.put("answerDigest", digest));
        job.setCapture(capture.put("answerAttempt", job.getAttempt()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public FeedbackProducerSelection.BoardHold holdBoard(long workspaceId, UUID reviewId) {
        return producers.holdBoard(workspaceId, reviewId);
    }

    /**
     * Seals an attempt whose submitted version ended: its open assignments end without a result, nothing of
     * the version is kept, and no producer is handed the review.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void sealEnded(
            AdmissionIdentity identity, ReviewJob job, String digest, FeedbackProducerSelection.BoardHold board) {
        var slugs = assignments.load(job).stream()
                .collect(
                        Collectors.toMap(value -> value.id().practiceId(), value -> value.practiceSlug(), (a, b) -> a));
        var withheld = assignments.withholdEndedVersion(job);
        var choice = producers.observationsOnly(job, board);
        job.setFeedbackProducer(choice.producer());
        job.setFeedbackProducerReason(choice.reason());
        var capture = job.getCapture() == null
                ? mapper.createObjectNode()
                : (ObjectNode) job.getCapture().deepCopy();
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
        var capture = job.getCapture() == null
                ? mapper.createObjectNode()
                : (ObjectNode) job.getCapture().deepCopy();
        var nonResults = capture.withArray("nonResults");
        for (var assignment : assignments.open(job)) {
            membership.fail(
                    job.getWorkspaceId(),
                    assignment.id(),
                    job.getId(),
                    ReviewWithholdings.unmeasured(reason),
                    "The attempt stopped before this practice could finish.");
            nonResults
                    .addObject()
                    .put("practiceSlug", assignment.practiceSlug())
                    .put("reason", reason.name());
        }
        job.setCapture(capture);
    }

    public AdmissionReceipt receipt(ReviewJob job) {
        output.applicability(job);
        var ids = results.ofJob(job.getWorkspaceId(), job.getReviewId(), job.getId(), job.getAttempt()).stream()
                .map(row -> row.getId())
                .toList();
        var withheld = items
                .findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(
                        job.getWorkspaceId(), job.getReviewId(), job.getId())
                .stream()
                .filter(row -> row.getState() == ReviewItemState.WITHHELD)
                .map(row ->
                        new WithheldItem(row.getPracticeId(), row.getItemId(), Objects.requireNonNull(row.getReason())))
                .toList();
        return new AdmissionReceipt(ids, withheld);
    }

    /** The attempts of the job that saved the results which the review holds. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Set<Integer> savedAttempts(ReviewJob job) {
        return judged(job)
                .map(detail -> detail.path("admissionAttempt").asInt())
                .collect(Collectors.toSet());
    }

    /** Whether the review holds a result that a workflow gave, not only the decision that a practice does not apply. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdsAnswer(ReviewJob job) {
        return judged(job).anyMatch(detail -> detail.has("answerDigest"));
    }

    private Stream<JsonNode> judged(ReviewJob job) {
        return items
                .findByWorkspaceIdAndReviewIdAndJobIdOrderByPracticeIdAscItemIdAsc(
                        job.getWorkspaceId(), job.getReviewId(), job.getId())
                .stream()
                .filter(row -> row.getState() == ReviewItemState.JUDGED)
                .map(row -> Objects.requireNonNull(row.getDetail()));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void finishSeal(ReviewJob job, String digest, FeedbackProducerSelection.BoardHold board) {
        var review = assignments.review(job);
        if (review.kind() == ReviewKind.ITEM) {
            var choice = producers.choose(job, review, digest, board);
            job.setFeedbackProducer(choice.producer());
            job.setFeedbackProducerReason(choice.reason());
        } else if (review.kind() == ReviewKind.SCAN) {
            // An operational review composes nothing (ADR 0167 decision 7), so no composition run starts for it. A scan
            // has no review pin: only its job says so.
            job.setFeedbackProducer(FeedbackProducer.OBSERVATIONS);
            job.setFeedbackProducerReason(FeedbackProducerReason.SCAN);
        }
        jobs.saveAndFlush(job);
        if (review.kind() == ReviewKind.ITEM && job.getFeedbackProducer() == FeedbackProducer.BOARD)
            producers.handOff(job);
    }
}
