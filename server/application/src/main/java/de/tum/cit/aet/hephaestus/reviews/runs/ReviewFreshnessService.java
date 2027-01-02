package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.evidence.spi.ReviewFreshness;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckFreshness;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewFreshnessService implements ReviewFreshness {
    private final ReviewRepository reviews;
    private final CheckFreshness freshness;

    @Override
    @Transactional(readOnly = true)
    public Currentness capturedCurrentness(long workspaceId, UUID reviewId) {
        var review = reviews.findByIdAndWorkspaceId(reviewId, workspaceId).orElseThrow();
        var revision = review.getItemVersion();
        if (revision == null) return Currentness.UNVERIFIABLE;
        return freshness.review(
                workspaceId, reviewId, review.getItemId(), new ItemVersion(revision, review.getBaseVersion()));
    }
}
