package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TrialReviewsService implements TrialReviews {
    private final ReviewRepository reviews;
    private final ReviewRequestAdmission admission;
    private final ReviewPracticeRepository practices;
    private final ReviewItemRepository items;
    private final SavedTrialInputs saved;
    private final WorkReadAccess access;

    @Override
    public Optional<UUID> replay(long workspaceId, UUID key, String digest) {
        return admission.replay(workspaceId, key, digest, ReviewKind.TRIAL);
    }

    @Override
    public Optional<Trial> find(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .filter(row -> !row.isSavedTrial()
                        || (!row.isTrialOfAnother(PersonAct.fromPrincipal().requireSelf())
                                && saved.available(workspaceId, reviewId)))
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
                        review.getReport()));
    }

    @Override
    public boolean mayRead(long workspaceId, Trial trial, long accountId) {
        return Objects.equals(trial.requestedById(), accountId)
                || access.permits(workspaceId, trial.itemId(), accountId);
    }

    @Override
    public List<TrialPractice> practices(long workspaceId, UUID reviewId) {
        return practices.findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, reviewId).stream()
                .map(practice -> new TrialPractice(
                        practice.getPracticeId(), practice.getPracticeVersionId(), practice.getCaptureDecision()))
                .toList();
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
    public Page<HistoryEntry> history(long workspaceId, long practiceId, Pageable page) {
        long reader = PersonAct.fromPrincipal().requireSelf();
        var rows = reviews.findTrialHistory(workspaceId, practiceId, page);
        var available = saved.availableTrials(workspaceId, reader, rows.getContent());
        return rows.map(row -> new HistoryEntry(
                row.versionId(),
                row.reviewId(),
                Objects.equals(row.requestedById(), reader) && (!row.saved() || available.contains(row.reviewId())),
                row.status(),
                row.createdAt()));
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
        reviews.deleteTrialsOf(workspaceId, practiceId);
    }
}
