package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptInputs;
import de.tum.cit.aet.hephaestus.reviews.context.CapturedInputs;
import de.tum.cit.aet.hephaestus.reviews.context.KeptCopy;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewAttemptPreparation;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepQuery;
import de.tum.cit.aet.hephaestus.work.evidence.AutomatedReviewReadinessDecision;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Decides whether a new attempt goes on with the copy of the work that an earlier attempt of its job captured. It does so
 * for all open practices together. Once the journal or a practice has a kept answer, that copy remains the basis of the
 * review as long as it is available and permitted.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class KeptCopies {
    private static final Logger log = LoggerFactory.getLogger(KeptCopies.class);

    private final EvidenceReceipts receipts;
    private final AttemptInputs inputs;
    private final ReviewJobAssignments assignments;
    private final PersonAiChoices choices;
    private final RunModelAdmission models;
    private final ReviewStepQuery journal;
    private final Clock clock;

    record Kept(KeptCopy copy, CapturedInputs inputs) {}

    /**
     * The job's current copy when every practice of {@code open} is checked on it and may still be. The caller has just
     * checked that the job may read the work and that the writers of the item allow the model. This asks for the other
     * writers in the copy, and compares the sources of every practice that the copy was captured for with the provider,
     * also of one that ended or reused a result: an open practice gets the whole folder, with the sources of all.
     *
     * @throws CheckoutUnverifiedException when the provider pauses access to the tool, so nobody can compare them
     */
    Optional<Kept> usable(ReviewJob job, List<ReviewAssignmentSnapshot> open) {
        var kept = receipts.currentCopy(job)
                .filter(copy -> copy.contents().expiresAt().isAfter(lastUse(job)))
                .filter(copy -> open.stream()
                        .allMatch(assignment ->
                                copy.practices().contains(assignment.practice().practiceId())))
                .orElse(null);
        if (kept == null) return Optional.empty();
        CapturedInputs captured;
        try {
            captured = inputs.captured(job).orElse(null);
        } catch (CheckoutUnverifiedException incomplete) {
            log.warn(
                    "The kept copy is not complete, so the work is captured again: jobId={}, reason={}",
                    job.getId(),
                    incomplete.reason().tag());
            return Optional.empty();
        }
        if (captured == null) return Optional.empty();
        var decided = captured.readiness().decisions().stream()
                .map(AutomatedReviewReadinessDecision::practiceSlug)
                .collect(Collectors.toSet());
        if (!open.stream().allMatch(assignment -> decided.contains(assignment.practiceSlug()))) return Optional.empty();
        if (choices.anyRefusesAi(kept.writers())) return Optional.empty();
        if (!holdsAnswer(job)) {
            for (String practice : decided) if (!current(job, practice)) return Optional.empty();
        }
        return Optional.of(new Kept(kept, captured));
    }

    boolean holdsAnswer(ReviewJob job) {
        var copy = job.getEvidenceCopyId();
        return assignments.hasSavedResults(job)
                || (copy != null && journal.hasKeptAnswer(job.getWorkspaceId(), job.getId(), copy));
    }

    /**
     * The end of the last upload of an attempt whose work starts now. The recorded files go when the copy expires, also
     * while an attempt runs, and another server then cannot build the attempt's folder. The work starts only after the
     * preparation, which has no limit of its own, so after a long one the upload can end later than this.
     */
    private Instant lastUse(ReviewJob job) {
        return clock.instant()
                .plusSeconds(ReviewAttemptPreparation.timeoutSeconds(
                        ReviewAttemptPreparation.measurementModel(job.getConfigSnapshot(), models)))
                .plus(SandboxLayout.RESULT_UPLOAD_GRACE);
    }

    private boolean current(ReviewJob job, String practiceSlug) {
        try {
            assignments.syncSources(job, practiceSlug);
        } catch (RuntimeException unreachable) {
            // Nothing shows that the copy is still current, so the work is captured again.
            log.warn(
                    "Could not compare the kept copy with its sources: jobId={}, practice={}, errorType={}",
                    job.getId(),
                    practiceSlug,
                    unreachable.getClass().getName());
            return false;
        }
        return assignments.startCurrentness(job, practiceSlug).currentness() == Currentness.CURRENT;
    }
}
