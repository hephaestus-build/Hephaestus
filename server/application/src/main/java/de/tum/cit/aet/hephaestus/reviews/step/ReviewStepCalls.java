package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling.Bill;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling.PracticeSession;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling.StepRefused;
import de.tum.cit.aet.hephaestus.agentruns.run.model.AttemptWork;
import de.tum.cit.aet.hephaestus.agentruns.run.model.PracticeModelPurpose;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository.ReviewJobCall;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.Claim;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** Binds a model call to the job whose run the caller holds until the ledger insert commits. */
@Service
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewStepCalls {
    private final OwnerScope owners;
    private final ReviewStepRepository steps;
    private final ReviewSnapshotQuery reviews;
    private final PracticeReviewProperties limits;

    public Optional<Bill> bill(ReviewJobCall job, int attempt, @Nullable PracticeSession session) {
        if (job.admitted()) {
            // The feedback writer works after the seal, outside the review program.
            if (session != null) throw new StepRefused();
            return Optional.of(new Bill(job.reviewId(), job.configSnapshot(), null, null));
        }
        var review = reviews.find(job.workspaceId(), job.reviewId()).orElse(null);
        if (review == null) return Optional.empty();
        var assigned = job.input().assignments();
        if (session == null || session.stepId() == null) throw new StepRefused();
        if (!job.isHeldBy(job.runId(), attempt)) return Optional.empty();
        owners.ofWorkspaceJob(job.workspaceId());
        var claim = new Claim(job.id(), job.runId(), ReviewRunKind.epoch(attempt));
        if (steps.lockAgentStep(job.workspaceId(), claim, session.stepId(), session.practiceId())
                .isEmpty()) throw new StepRefused();
        boolean planned = assigned.stream()
                .anyMatch(id -> id.reviewId().equals(job.reviewId()) && id.practiceId() == session.practiceId());
        boolean usesAgent = review.practices().stream()
                .filter(p -> p.practiceId() == session.practiceId())
                .flatMap(p -> p.method().models().stream())
                .anyMatch(slot -> slot.slot().equals(PracticeModelPurpose.REVIEW_AGENT.slot()) && slot.model() != null);
        if (!planned || !usesAgent) throw new StepRefused();
        var limit = new AttemptWork(
                (long) PracticeReviewProperties.WORK_MARGIN * limits.practiceModelCalls(),
                (long) PracticeReviewProperties.WORK_MARGIN * limits.practiceInputTokens(),
                (long) PracticeReviewProperties.WORK_MARGIN * limits.practiceOutputTokens(),
                ReviewCallLimits.STANDARD.modelCallsOfAgent());
        return Optional.of(new Bill(job.reviewId(), job.configSnapshot(), session, limit));
    }
}
