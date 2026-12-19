package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamAiReviewCheckService implements TeamAiReviewCheck {
    private final ReviewRepository reviews;
    private final ItemIndexService items;
    private final TeamAiPermission permission;

    // The proxy asks before every model call, so the cost does not grow with the review's assignments: one read of the
    // review and its practices, and at most one item, through the item index that owns it.
    @Override
    @Transactional(readOnly = true)
    public boolean permits(long workspaceId, UUID reviewId) {
        return reviews.teamWorkShape(workspaceId, reviewId, ItemKind.TEAM_WORK_PREFIX)
                .map(shape -> !(shape.getTeam() || isTeamItem(workspaceId, shape.getItemId()))
                        || permission.permitsTeamWork(workspaceId))
                .orElse(false);
    }

    private boolean isTeamItem(long workspaceId, long itemId) {
        return items.find(workspaceId, itemId)
                .map(item -> item.ref().kind().isTeamWork())
                .orElse(false);
    }
}
