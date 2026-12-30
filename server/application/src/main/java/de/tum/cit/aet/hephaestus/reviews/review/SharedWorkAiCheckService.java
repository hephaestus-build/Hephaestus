package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.SharedWorkAiCheck;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.SharedWorkAiPermission;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class SharedWorkAiCheckService implements SharedWorkAiCheck {
    private final ReviewRepository reviews;
    private final SharedWorkAiPermission permission;
    private final Members members;

    // The authority check asks before every model call, so this reads the review's own row and nothing else.
    @Override
    @Transactional(readOnly = true)
    public boolean permits(long workspaceId, UUID reviewId) {
        return reviews.findAudienceRow(workspaceId, reviewId)
                .filter(review ->
                        review.audience() != ReviewAudience.BOARD || permission.permitsSharedWork(workspaceId))
                .isPresent();
    }
}
