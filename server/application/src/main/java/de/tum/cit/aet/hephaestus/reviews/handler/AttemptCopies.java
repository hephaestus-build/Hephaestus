package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.agentruns.task.TaskEnvelope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedInputs;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessReport;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Prepares the inputs of an attempt from the captured work: from the copy that an earlier attempt of the job kept, or
 * from a new one. The files that belong to the attempt are built the same way for both.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class AttemptCopies {
    private final JobEvidenceFiles files;
    private final KeptCopies keptCopies;
    private final ReadyPracticeInputs readyInputs;
    private final ObjectMapper mapper;

    /**
     * Goes on with the kept copy; empty when the {@code open} practices need a new one.
     *
     * @param expiresAt as in {@link #publish}
     */
    Optional<PreparedJobInputs> reuse(
            ReviewJob job, ReviewSnapshot review, List<ReviewAssignmentSnapshot> open, @Nullable Instant expiresAt) {
        return keptCopies.usable(job, open).flatMap(kept -> {
            var report = kept.inputs()
                    .readiness()
                    .of(open.stream()
                            .map(ReviewAssignmentSnapshot::practiceSlug)
                            .collect(Collectors.toSet()));
            return files.reuse(
                    job,
                    kept.copy(),
                    attemptFiles(job, review, open, kept.inputs(), report),
                    kept.inputs().unreadIssues(),
                    report,
                    expiresAt);
        });
    }

    /**
     * Publishes the work that this attempt captured, as the job's copy. The attempt's copies of the occasion's record are
     * kept no longer than the record itself. When no practice is ready, the report runs none, and the attempt seals
     * without a sandbox.
     */
    PreparedJobInputs publish(
            ReviewJob job,
            ReviewSnapshot review,
            List<ReviewAssignmentSnapshot> open,
            PreparedEvidence evidence,
            CapturedInputs inputs,
            @Nullable Instant expiresAt) {
        var attemptFiles = attemptFiles(job, review, open, inputs, inputs.readiness());
        var staged = new LinkedHashMap<>(evidence.files());
        staged.putAll(attemptFiles);
        return files.prepare(
                job,
                evidence.withFiles(staged),
                inputs.readiness(),
                new JobEvidenceFiles.Captured(inputs, attemptFiles.keySet()),
                expiresAt);
    }

    /**
     * The files that belong to one attempt: the catalog and the inputs of the practices that it runs, and its task. They
     * follow from the pinned practices and from what the copy holds, and read nothing else.
     */
    private Map<String, byte[]> attemptFiles(
            ReviewJob job,
            ReviewSnapshot review,
            List<ReviewAssignmentSnapshot> open,
            CapturedInputs inputs,
            AutomatedReviewReadinessReport report) {
        var ready = open.stream()
                .filter(a -> report.decisions().stream()
                        .anyMatch(d -> d.practiceSlug().equals(a.practiceSlug()) && report.runs(d)))
                .toList();
        var grantedContext = new LinkedHashMap<ReviewAssignmentId, List<String>>();
        for (var assignment : open) {
            var paths = inputs.contextPaths().get(assignment.practice().practiceId());
            if (paths != null) grantedContext.put(assignment.id(), paths);
        }
        var staged = new LinkedHashMap<String, byte[]>();
        readyInputs.stage(staged, job.getId(), review, ready, grantedContext, inputs.item(), inputs.startedAt());
        staged.put(
                SandboxLayout.TASK_ENVELOPE_FILENAME,
                mapper.writeValueAsBytes(
                        TaskEnvelope.practiceReview(review.id(), job.getId(), job.getAttempt(), job.getWorkspaceId())));
        return staged;
    }
}
