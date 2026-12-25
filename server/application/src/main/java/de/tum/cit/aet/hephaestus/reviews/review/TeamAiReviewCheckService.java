package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeAssignments;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamAiReviewCheckService implements TeamAiReviewCheck {
    private final ReviewRepository reviews;
    private final ReviewPracticeAssignments practices;
    private final ItemIndexService items;
    private final TeamAiPermission permission;

    // The proxy asks before every model call, so the cost does not grow with the review's assignments: one read of the
    // review and its pins, one read of the pins' scan kinds for a scan, and at most one item, through the item index
    // that owns it.
    @Override
    @Transactional(readOnly = true)
    public boolean permits(long workspaceId, UUID reviewId) {
        var rows = reviews.teamWorkShape(workspaceId, reviewId);
        if (rows.isEmpty()) return false;
        var shape = rows.getFirst();
        if (ReviewAudience.TEAM.name().equals(shape.getAudience())) return permission.permitsTeamWork(workspaceId);
        if (ReviewKind.SCAN.name().equals(shape.getKind())) {
            // The database confines each assignment of a scan to an item of the kind that its practice declares, so
            // the pins' scan kinds cover every assignment without reading them.
            Set<Long> pins = rows.stream()
                    .map(ReviewRepository.TeamWorkShape::getVersionId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toUnmodifiableSet());
            var scopes = practices.scanScopes(workspaceId, pins);
            // A pin that the workspace does not hold cannot be checked, so the check refuses.
            if (scopes.size() != pins.size()) return false;
            if (scopes.values().stream().anyMatch(TeamAiReviewCheckService::scansTeamItems)) {
                return permission.permitsTeamWork(workspaceId);
            }
        }
        return !isSubmittedItem(workspaceId, shape.getItemId()) || permission.permitsTeamWork(workspaceId);
    }

    private static boolean scansTeamItems(ReviewPracticeAssignments.ScanScope scope) {
        String kind = scope.itemKind();
        return kind != null && kind.startsWith(ItemKind.TEAM_WORK_PREFIX);
    }

    private boolean isSubmittedItem(long workspaceId, long itemId) {
        return items.find(workspaceId, itemId)
                .map(item -> item.ref().kind().isSubmittedWork())
                .orElse(false);
    }
}
