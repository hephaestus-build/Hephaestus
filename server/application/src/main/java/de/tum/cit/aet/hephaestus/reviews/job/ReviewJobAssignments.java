package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.review.TrialStarts;
import de.tum.cit.aet.hephaestus.reviews.spi.EndedVersionAssignments;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStartCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery.KindAndOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import de.tum.cit.aet.hephaestus.reviews.spi.WithheldItem;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "jobs", propagate = false)
public class ReviewJobAssignments {
    private final ReviewSnapshotQuery reviews;
    private final ReviewAssignmentQuery assignments;
    private final ReviewAssignmentStore membership;
    private final ReviewFreshness freshness;
    private final EndedVersionAssignments endedVersions;
    private final Practices practices;
    private final StoppedPractices stoppedPractices;
    private final SavedTrialInputs savedTrials;
    private final TrialStarts trialStarts;

    /** {@link TrialStarts#mustWait} for the review of the job. */
    boolean trialWaits(ReviewJob job) {
        return trialStarts.mustWait(job.getWorkspaceId(), job.getReviewId());
    }

    public boolean savedTrial(ReviewJob job) {
        return savedTrials.saved(job.getWorkspaceId(), job.getReviewId());
    }

    /** {@link SavedTrialInputs#check} for the review of the job. */
    public Instant checkSavedTrial(ReviewJob job) {
        return savedTrials.check(job.getWorkspaceId(), job.getReviewId());
    }

    public SavedTrialInputs.Prepared prepareSavedTrial(ReviewJob job) {
        return savedTrials.prepare(job.getWorkspaceId(), job.getReviewId());
    }

    SavedTrialInputs.State caseState(long workspaceId, UUID reviewId) {
        return savedTrials.state(workspaceId, reviewId);
    }

    public ReviewSnapshot review(ReviewJob job) {
        return reviews.find(job.getWorkspaceId(), job.getReviewId())
                .filter(review -> review.id().equals(job.getReviewId()) && review.workspaceId() == job.getWorkspaceId())
                .orElseThrow(() -> invalid("The review does not belong to this job's workspace"));
    }

    /** The kind and origin of the job's review, also when its item was removed: {@link #review} then refuses. */
    public KindAndOrigin kindAndOrigin(ReviewJob job) {
        return reviews.kindAndOrigin(job.getWorkspaceId(), job.getReviewId())
                .orElseThrow(() -> invalid("The review does not belong to this job's workspace"));
    }

    /** The job's frozen assignments by practice slug, also when the item was removed: {@link #load} then refuses. */
    public Map<String, ReviewAssignmentId> bySlug(ReviewJob job) {
        var frozen = job.getInput().assignments();
        var slugs = practices.practices(
                job.getWorkspaceId(),
                frozen.stream().map(ReviewAssignmentId::practiceId).collect(Collectors.toSet()));
        return frozen.stream()
                .filter(id -> slugs.containsKey(id.practiceId()))
                .collect(Collectors.toMap(
                        id -> Objects.requireNonNull(slugs.get(id.practiceId())).slug(), Function.identity()));
    }

    public List<ReviewAssignmentSnapshot> load(ReviewJob job) {
        return load(job.getWorkspaceId(), job.getReviewId(), job.getInput());
    }

    public List<ReviewAssignmentSnapshot> load(long workspaceId, UUID reviewId, ReviewJobInput input) {
        ReviewSnapshot review = reviews.find(workspaceId, reviewId)
                .orElseThrow(() -> invalid("The review is unavailable in this workspace"));
        if (input.assignments().stream().anyMatch(id -> !id.reviewId().equals(reviewId)))
            throw invalid("The frozen assignment does not match the job input");
        var byPractice = assignments.findForItem(
                workspaceId,
                reviewId,
                input.itemId(),
                input.assignments().stream().map(ReviewAssignmentId::practiceId).toList());
        return input.assignments().stream()
                .map(id -> {
                    var assignment = byPractice.get(id.practiceId());
                    if (assignment == null) throw invalid("A frozen review assignment is unavailable");
                    if (!assignment.id().equals(id)
                            || !id.reviewId().equals(review.id())
                            || id.itemId() != input.itemId()
                            || assignment.item().workspaceId() != workspaceId
                            || assignment.item().itemId() != id.itemId()
                            || assignment.practice().practiceId() != id.practiceId()
                            || assignment.version() == null
                            || assignment.version().value().isBlank()
                            || assignment.practiceSlug().isBlank()) {
                        throw invalid("The frozen assignment does not match the job input");
                    }
                    boolean pinned = review.practices().stream()
                            .anyMatch(practice -> practice.practiceId()
                                            == assignment.practice().practiceId()
                                    && practice.practiceVersionId()
                                            == assignment.practice().practiceVersionId()
                                    && practice.reviewDigest()
                                            .equals(assignment.practice().reviewDigest())
                                    && practice.method()
                                            .equals(assignment.practice().method()));
                    if (!pinned)
                        throw invalid("The assignment's practice version or method is not pinned by the review");
                    return assignment;
                })
                .toList();
    }

    /** {@link ReviewFreshness#startCurrentness} for the practice that {@link #start} starts; it holds no lock. */
    public PracticeStartCheck startCurrentness(ReviewJob job, String practiceSlug) {
        return freshness.startCurrentness(
                job.getWorkspaceId(), assigned(job, practiceSlug).id());
    }

    public boolean start(ReviewJob job, String practiceSlug, PracticeStartCheck checked) {
        return freshness.start(
                job.getWorkspaceId(), assigned(job, practiceSlug).id(), job.getId(), job.getAttempt(), checked);
    }

    private ReviewAssignmentSnapshot assigned(ReviewJob job, String practiceSlug) {
        return load(job).stream()
                .filter(row -> row.practiceSlug().equals(practiceSlug))
                .findFirst()
                .orElseThrow(() -> invalid("The practice is not assigned to this invocation"));
    }

    /** {@link ReviewFreshness#syncSources} for the practice that {@link #start} starts; it runs with no transaction. */
    public void syncSources(ReviewJob job, String practiceSlug) {
        load(job).stream()
                .filter(row -> row.practiceSlug().equals(practiceSlug))
                .findFirst()
                .ifPresent(assignment -> freshness.syncSources(job.getWorkspaceId(), assignment.id()));
    }

    /** {@link ReviewFreshness#syncResults} for the results that a feedback package rests on. */
    public void syncBasis(long workspaceId, Collection<UUID> resultIds) {
        freshness.syncResults(workspaceId, resultIds);
    }

    /** Practices refused at capture do not become missing result submissions. */
    public List<ReviewAssignmentSnapshot> admissible(ReviewJob job) {
        var captured = job.getCapture();
        var pinned = load(job);
        if (captured == null || !captured.path("readiness").path("decisions").isArray()) return pinned;
        var ready = new HashSet<String>();
        for (var decision : captured.path("readiness").path("decisions"))
            if (decision.path("ready").asBoolean(false)
                    && !captured.path("readiness")
                            .path("applicability")
                            .path(decision.path("practiceSlug").asString())
                            .path("absent")
                            .asBoolean(false))
                ready.add(decision.path("practiceSlug").asString());
        var reused = reusedPractices(job);
        return pinned.stream()
                .filter(assignment -> ready.contains(assignment.practiceSlug()))
                .filter(assignment -> !reused.contains(assignment.practice().practiceId()))
                .toList();
    }

    /** The practices that an admin stopped after the review was asked for: {@link StoppedPractices#ofReview}. */
    public Set<Long> stopped(ReviewJob job) {
        return stoppedPractices.ofReview(job.getWorkspaceId(), job.getReviewId());
    }

    private Set<Long> reusedPractices(ReviewJob job) {
        return membership.reusedPractices(job.getWorkspaceId(), job.getReviewId(), job.getId());
    }

    public boolean hasStaged(ReviewJob job) {
        return membership.hasStaged(job.getWorkspaceId(), job.getReviewId(), job.getId());
    }

    /** Ends what the attempt holds open, once the submitted version that its review reads has ended. */
    public List<WithheldItem> withholdEndedVersion(ReviewJob job) {
        return endedVersions.withholdEndedVersion(
                job.getWorkspaceId(), job.getReviewId(), job.getId(), job.getAttempt());
    }

    public boolean readyToSeal(ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        return hasStaged(job) && nothingOpen(job, assigned);
    }

    /**
     * Whether the next attempt of the job needs no model call: each practice ended, or the job's capture decided that
     * it does not apply. An ended practice never opens again, and only an attempt with an open practice captures anew.
     */
    public boolean nothingOpen(ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        return open(job, assigned).isEmpty();
    }

    public List<ReviewAssignmentSnapshot> open(ReviewJob job) {
        return open(job, load(job));
    }

    private List<ReviewAssignmentSnapshot> open(ReviewJob job, List<ReviewAssignmentSnapshot> assigned) {
        var ended = membership.endedPractices(job.getWorkspaceId(), job.getReviewId(), job.getId());
        var captured = job.getCapture();
        return assigned.stream()
                .filter(assignment -> !ended.contains(assignment.practice().practiceId()))
                .filter(assignment -> captured == null
                        || !captured.path("readiness")
                                .path("applicability")
                                .path(assignment.practiceSlug())
                                .path("absent")
                                .asBoolean(false))
                .toList();
    }

    private static JobPreparationException invalid(String message) {
        return new JobPreparationException(JobPreparationException.Reason.INPUT_CONTRACT_INVALID, message);
    }
}
