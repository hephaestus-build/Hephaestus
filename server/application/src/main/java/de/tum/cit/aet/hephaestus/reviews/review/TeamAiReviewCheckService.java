package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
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
    private final Practices practices;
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
            // The scan writer checks each file against the kind that the pinned practice declares, so
            // the pins' scan kinds cover every assignment without reading them.
            Set<Long> pins = rows.stream()
                    .map(ReviewRepository.TeamWorkShape::getVersionId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toUnmodifiableSet());
            var scanned = practices.versions(workspaceId, pins);
            // A missing pin or an unreadable definition cannot establish the kind of work.
            if (scanned.size() != pins.size() || scanned.values().stream().anyMatch(pin -> !pin.readable())) {
                return false;
            }
            if (scanned.values().stream()
                    .map(VersionFacts::scannedKind)
                    .anyMatch(kind -> kind != null && kind.startsWith(ItemKind.TEAM_WORK_PREFIX))) {
                return permission.permitsTeamWork(workspaceId);
            }
        }
        return !isSubmittedItem(workspaceId, shape.getItemId()) || permission.permitsTeamWork(workspaceId);
    }

    private boolean isSubmittedItem(long workspaceId, long itemId) {
        return items.find(workspaceId, itemId)
                .map(item -> item.ref().kind().isSubmittedWork())
                .orElse(false);
    }
}
