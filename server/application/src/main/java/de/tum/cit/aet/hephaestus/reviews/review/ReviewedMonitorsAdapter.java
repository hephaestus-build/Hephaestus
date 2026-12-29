package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.ReviewedMonitors;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ReviewedMonitorsAdapter implements ReviewedMonitors {
    private final ReviewSettingsRepository settings;
    private final ReviewRepositorySelection targets;

    @Override
    public Set<Long> inScope(long workspaceId, Set<Long> monitorIds) {
        if (settings.modes(workspaceId).orElseThrow().repositories() == ReviewScopeMode.ALL) return monitorIds;
        return targets.selectedMonitors(workspaceId, monitorIds);
    }
}
