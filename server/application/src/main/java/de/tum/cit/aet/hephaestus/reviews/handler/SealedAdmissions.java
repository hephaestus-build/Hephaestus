package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobInput;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * The admission of a sealed review, read by ids and given as values, for a reader that composes feedback from the
 * review's results outside Reviews, such as the mentor's practice-page session. That reader holds no job row.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "admission", propagate = false)
public class SealedAdmissions {
    private final ReviewJobRepository jobs;
    private final ReviewJobAssignments assignments;
    private final AttemptCopyReceipts receipts;

    /** The job that sealed the review, while it still holds the admission that {@code admissionDigest} names. */
    public Optional<Sealed> find(UUID jobId, long workspaceId, UUID reviewId, String admissionDigest) {
        return jobs.findByIdAndWorkspaceId(jobId, workspaceId)
                .filter(job -> job.getReviewId().equals(reviewId))
                // The same test as the admitted attempt's: a digest without an attempt is not admitted.
                .filter(ResultAdmissionService::isAdmitted)
                .filter(job -> admissionDigest.equals(job.getAdmissionDigest()))
                .map(job -> new Sealed(
                        job.getId(),
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        job.getRunId(),
                        ResultAdmissionService.citationAttempt(job),
                        job.getInput(),
                        composerModel(job)));
    }

    /** The slug of each practice that the job reviewed, by practice id. */
    public Map<Long, String> practiceSlugs(Sealed sealed) {
        var slugs = new HashMap<Long, String>();
        assignments
                .load(sealed.workspaceId(), sealed.reviewId(), sealed.input())
                .forEach(
                        assignment -> slugs.putIfAbsent(assignment.practice().practiceId(), assignment.practiceSlug()));
        return slugs;
    }

    /** The attempt whose results the job admitted, while the job still holds the seal's admission. */
    public Optional<Integer> admittedAttempt(UUID jobId, long workspaceId, UUID reviewId, String admissionDigest) {
        return jobs.admittedAttempt(jobId, workspaceId, reviewId, admissionDigest);
    }

    /**
     * Whether somebody who wrote what the review's sealed captures hold refuses AI now
     * ({@link AttemptCopyReceipts#writerRefusesAi}). It is asked before each call to a model that reads the results.
     */
    public boolean writerRefusesAi(long workspaceId, UUID reviewId) {
        return jobs.findAdmitted(reviewId, workspaceId).stream()
                .anyMatch(job -> receipts.writerRefusesAi(
                        job.id(), workspaceId, Objects.requireNonNull(job.admissionAttempt())));
    }

    /** The model that the job froze, as AI Models stored it, or empty when the workspace has no such job. */
    public Optional<JsonNode> frozenModel(UUID jobId, long workspaceId) {
        return jobs.findByIdAndWorkspaceId(jobId, workspaceId).map(ReviewJob::getConfigSnapshot);
    }

    /** The current database time, including time spent waiting for a row lock in the caller's transaction. */
    public Instant databaseClock() {
        return jobs.databaseClock();
    }

    /** The model that the job froze at admission, which the composer runs on ({@code ConfigSnapshot#model()}). */
    public static @Nullable String composerModel(ReviewJob job) {
        var snapshot = job.getConfigSnapshot();
        if (snapshot == null) return null;
        var model = snapshot.path("model").path("upstreamModelId");
        return model.isString() && !model.asString().isBlank() ? model.asString() : null;
    }

    /**
     * A sealed job as values.
     *
     * @param citationAttempt the attempt whose capture the admitted results cite
     * @param composerModel the model that the job froze at admission; null when it froze none
     */
    @NamedInterface(name = "admission", propagate = false)
    public record Sealed(
            UUID jobId,
            long workspaceId,
            UUID reviewId,
            UUID runId,
            int citationAttempt,
            ReviewJobInput input,
            @Nullable String composerModel) {}
}
