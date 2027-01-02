package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.ai.budgets.runtime.DeletedReviewCalls;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.NotReadLine;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TrialReviewsService implements TrialReviews {
    private final Optional<RuntimeControls> controls;
    private final ReviewRepository reviews;
    private final ReviewRequestAdmission admission;
    private final ReviewPracticeRepository practices;
    private final ReviewItemRepository items;
    private final SavedTrialInputs saved;
    private final StandingWorkspaceAccess admins;
    private final WorkReadAccess access;
    private final DeletedReviewCalls calls;
    private final ReviewTermination termination;

    @Override
    public Optional<UUID> replay(long workspaceId, UUID key, String digest) {
        return admission.replay(workspaceId, key, digest, ReviewKind.TRIAL);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void cancelSaved(PersonAct act, long workspaceId, UUID trial) {
        long owner = act.requireSelf();
        var review = reviews.findByIdAndWorkspaceId(trial, workspaceId)
                .filter(row -> row.isSavedTrial() && row.getOrigin() == ReviewOrigin.TRIAL)
                .filter(row ->
                        Objects.equals(row.getRequestedById(), owner) && admins.mayAdminister(workspaceId, owner))
                .filter(saved::available)
                .orElseThrow(() -> new EntityNotFoundException("We could not find this case or comparison."));
        termination.cancel(workspaceId, review.getId());
    }

    @Override
    public Optional<Trial> find(long workspaceId, UUID reviewId, long accountId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .filter(row -> !row.isSavedTrial()
                        || !row.isTrialOfAnother(PersonAct.fromPrincipal().requireSelf()))
                .filter(row -> row.getOrigin() == ReviewOrigin.TRIAL)
                .filter(row -> Objects.equals(row.getRequestedById(), accountId)
                        && admins.mayAdminister(workspaceId, accountId))
                .map(review -> new Trial(
                        review.getId(),
                        review.getOrigin(),
                        review.getRequestedById(),
                        review.getAudience(),
                        review.getItemId(),
                        review.getItemVersion(),
                        review.getVersionKind(),
                        review.getStatus(),
                        review.getStopReason(),
                        review.getCreatedAt(),
                        review.getCompletedAt(),
                        review.getReport(),
                        detailWithheldReason(review, accountId)));
    }

    private @Nullable DetailWithheldReason detailWithheldReason(Review review, long accountId) {
        if (review.getReport() == null) return null;
        if (review.isSavedTrial() && review.getSavedCaseId() == null) return DetailWithheldReason.SOURCE_REMOVED;
        if (!saved.available(review) || !access.permitsTrialQuotes(review, accountId))
            return DetailWithheldReason.ACCESS_REQUIRED;
        return null;
    }

    @Override
    public List<TrialPractice> practices(long workspaceId, UUID reviewId) {
        var omitted = new HashMap<Long, String>();
        for (var row : practices.trialCoverage(workspaceId, reviewId)) {
            var line = NotReadLine.from(row.getClosure());
            if (line != null) omitted.put(row.getPracticeId(), line);
        }
        return practices.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, reviewId).stream()
                .map(practice -> new TrialPractice(
                        practice.getPracticeId(),
                        practice.getPracticeVersionId(),
                        omitted.get(practice.getPracticeId())))
                .toList();
    }

    @Override
    public List<Long> people(long workspaceId, UUID reviewId) {
        return items.people(workspaceId, reviewId);
    }

    @Override
    public List<TrialItem> items(long workspaceId, UUID reviewId) {
        return items.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspaceId, reviewId).stream()
                .map(item -> new TrialItem(item.getState(), item.getReason(), item.getDetail()))
                .toList();
    }

    @Override
    public List<TrialRun> runs(long workspaceId, Set<Long> versionIds) {
        return versionIds.isEmpty() ? List.of() : reviews.findTrialRuns(workspaceId, versionIds);
    }

    @Override
    public Map<Long, String> trialTags(long workspaceId, Set<Long> practiceIds) {
        if (practiceIds.isEmpty()) return Map.of();
        var digests = new HashMap<Long, CanonicalDigest>();
        for (var trial : reviews.findTrialStates(workspaceId, practiceIds)) {
            digests.computeIfAbsent(trial.practiceId(), ignored -> new CanonicalDigest())
                    .add(trial.reviewId().toString())
                    .add(trial.status().name())
                    .add(trial.practiceStatus().name());
        }
        var tags = new HashMap<Long, String>();
        digests.forEach((id, digest) -> tags.put(id, digest.hex()));
        return tags;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteAll(long workspaceId, long practiceId) {
        controls.ifPresent(c -> c.eraseBeforeDeletion(workspaceId, practiceId));
        var trials = reviews.lockTrialsOf(workspaceId, practiceId);
        if (trials.isEmpty()) return;
        calls.settle(workspaceId, trials);
        reviews.deleteTrials(workspaceId, trials);
    }
}
