package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.practices.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.workspace.spi.TeamAiPermission;
import java.util.HashSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamAiReviewCheckService implements TeamAiReviewCheck {
    private static final String TEAM_ITEM_NAMESPACE = "team.";

    private final ReviewRepository reviews;
    private final ReviewItemRepository members;
    private final ItemIndexService items;
    private final TeamAiPermission permission;

    @Override
    @Transactional(readOnly = true)
    public boolean permits(long workspaceId, UUID reviewId) {
        return reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .map(review -> permits(workspaceId, review))
                .orElse(false);
    }

    private boolean permits(long workspaceId, Review review) {
        if (review.getAudience() == ReviewAudience.TEAM) return permission.permitsTeamWork(workspaceId);
        var ids = new HashSet<>(members.itemIds(workspaceId, review.getId()));
        ids.add(review.getItemId());
        var found = items.findAll(workspaceId, ids);
        if (found.size() != ids.size()) return false;
        boolean team = found.values().stream()
                .anyMatch(item -> item.kind().value().startsWith(TEAM_ITEM_NAMESPACE));
        return !team || permission.permitsTeamWork(workspaceId);
    }
}
