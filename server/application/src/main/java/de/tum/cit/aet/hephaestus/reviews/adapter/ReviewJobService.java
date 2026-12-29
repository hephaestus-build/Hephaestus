package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmModelUnavailableException;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModel;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobInput;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobStateConflictException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMethodVerifier;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueue;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWriteGuard;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewJobService implements ReviewQueue {

    private static final Logger log = LoggerFactory.getLogger(ReviewJobService.class);
    private final ReviewJobRepository jobs;
    private final ReviewWriteGuard writeGuard;
    private final ReviewJobAssignments assignments;
    private final ReviewAssignmentStore assignmentStore;
    private final ReviewMemberAiPolicy policy;
    private final RunModelAdmission models;
    private final ReviewMethodVerifier methods;
    private final AgentRuns runs;

    @Override
    @Transactional
    public UUID enqueue(ReviewSnapshot review, long itemId, List<ReviewAssignmentId> selected) {
        if (selected.isEmpty()) throw new IllegalArgumentException("A review job needs assigned practices");
        writeGuard.lock(review.workspaceId(), review.id());
        var active = jobs.findByReviewIdAndWorkspaceIdAndStatusIn(
                review.id(), review.workspaceId(), Set.of(ReviewJobStatus.QUEUED, ReviewJobStatus.RUNNING));
        if (active.isPresent()) {
            if (!active.get().getInput().equals(new ReviewJobInput(itemId, selected))) {
                throw new ReviewJobStateConflictException("The review already has another active invocation");
            }
            return active.get().getId();
        }
        ReviewJob job = new ReviewJob();
        job.setId(UUID.randomUUID());
        job.setReviewId(review.id());
        job.setWorkspaceId(review.workspaceId());
        job.setInput(new ReviewJobInput(itemId, selected));
        job.setRunId(runs.enqueue(
                        review.workspaceId(),
                        AgentRunKind.REVIEW,
                        runBand(review.origin()),
                        ReviewRunKind.subject(review.id()),
                        null)
                .id());
        var pinned = assignments.load(job);
        if (ReviewMethodVerifier.programsOnly(pinned)) {
            if (!policy.permitsReview(job, pinned)
                    || !policy.permitsSharedWork(job.getWorkspaceId(), job.getReviewId()))
                throw new ReviewJobStateConflictException("The review is no longer permitted");
            var feedback = review.kind() == ReviewKind.ITEM
                            && review.origin() != ReviewOrigin.BACKFILL
                            && !review.item().kind().isCapturedWork()
                    ? policy.route(job, pinned)
                            .flatMap(models::freeze)
                            .map(FrozenRunModel::json)
                            .orElse(null)
                    : null;
            job.setConfigSnapshot(ReviewJob.programConfig(feedback));
        } else {
            var route = policy.route(job)
                    .orElseThrow(
                            () -> new ReviewJobStateConflictException("No permitted model serves these assignments"));
            var frozen = models.freeze(route)
                    .orElseThrow(() -> new LlmModelUnavailableException("The configured model is not available"));
            methods.requireReviewModel(pinned, route);
            job.setConfigSnapshot(frozen.json());
        }
        jobs.saveAndFlush(job);
        assignmentStore.bind(review.workspaceId(), review.id(), job.getId(), selected);
        UUID jobId = job.getId();
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "agent.job.queued")
                .addKeyValue(StructuredLogKeys.JOB_ID, jobId)
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, review.workspaceId())
                .addKeyValue("review.id", review.id())
                .addKeyValue("job.phase", "queue")
                .addKeyValue("job.outcome", "queued")
                .addKeyValue("duration.ms", 0)
                .log("Agent job lifecycle transition"));
        return jobId;
    }

    @Transactional(readOnly = true)
    public ReviewJob getJob(long workspaceId, UUID jobId) {
        return jobs.findByIdAndWorkspaceId(jobId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("ReviewJob", jobId.toString()));
    }

    /**
     * The claim band of a review's run. A person waits for a requested review or a trial, so it goes first. Scheduled and
     * backfilled reviews wait behind event reviews. The model calls of a review have a band of their own, which
     * {@code ReviewAttemptCalls} gives.
     */
    private static AgentRunBand runBand(ReviewOrigin origin) {
        return switch (origin) {
            case REQUEST, TRIAL -> AgentRunBand.INTERACTIVE;
            case EVENT -> AgentRunBand.BATCH;
            case SCHEDULE, BACKFILL -> AgentRunBand.BACKGROUND;
        };
    }
}
