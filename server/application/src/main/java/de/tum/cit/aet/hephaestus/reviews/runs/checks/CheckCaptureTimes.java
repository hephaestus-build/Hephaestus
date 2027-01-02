package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.context.evidence.ReadVersions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** When the review of each permitted check read the work. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CheckCaptureTimes {
    private final ReadVersions versions;

    /**
     * By check id, when the review of each of {@code rows} that {@code checks} permits read its sources. A row whose
     * review recorded no time is absent.
     */
    Map<UUID, Instant> of(long workspaceId, List<ReviewCheck> rows, Map<UUID, CheckSourceAuthorization.Check> checks) {
        var permitted = rows.stream()
                .filter(row -> row.getWorkspaceId() == workspaceId)
                .filter(row -> {
                    var check = checks.get(row.getId());
                    return check != null && check.permitted();
                })
                .toList();
        if (permitted.isEmpty()) return Map.of();
        return versions.times(
                workspaceId, permitted.stream().map(ReviewCheck::getId).toList());
    }
}
