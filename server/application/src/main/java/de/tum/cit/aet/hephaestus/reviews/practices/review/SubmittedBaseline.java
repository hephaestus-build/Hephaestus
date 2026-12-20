package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Which earlier version a review of a submitted version may be compared with (ADR 0165). */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class SubmittedBaseline {
    private final ReviewRepository reviews;
    private final ItemIndexService items;
    private final SubmittedVersions versions;

    /**
     * Whether a result that read {@code priorVersion} may be the baseline of {@code review}'s result for the practice.
     * For a review of a submitted version, only the version of the newest earlier closed review of the item and setup
     * that pins the practice may, and only while it stands: an older result never takes the place of an ended one. Any
     * other review has no such rule.
     */
    public boolean admits(Review review, long practiceId, @Nullable String priorVersion) {
        if (review.getVersionKind() != ReviewVersionKind.SUBMITTED_VERSION) return true;
        long workspaceId = review.getWorkspaceId();
        var baseline = reviews.findBaselineVersion(workspaceId, review.getId(), practiceId)
                .orElse(null);
        if (baseline == null || !baseline.equals(priorVersion)) return false;
        var version = items.find(workspaceId, review.getItemId())
                .map(item -> SubmittedVersions.Ref.of(item.ref().sourceId(), baseline))
                .orElse(null);
        return version != null
                && versions.states(workspaceId, List.of(version)).get(version) == SubmittedVersions.State.AVAILABLE;
    }
}
