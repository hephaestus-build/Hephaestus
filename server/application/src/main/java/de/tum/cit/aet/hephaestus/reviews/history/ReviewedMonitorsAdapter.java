package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.ReviewedMonitors;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewRepositorySelection;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewRepositoryTarget;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewSettingsRepository;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewedMonitorsAdapter implements ReviewedMonitors {
    private final ReviewSettingsRepository settings;
    private final ReviewRepositorySelection targets;
    private final MonitoredRepositoryQuery monitored;

    @Override
    public Set<Long> inScope(long workspaceId, Set<Long> monitorIds) {
        if (settings.modes(workspaceId).orElseThrow().repositories() == ReviewScopeMode.ALL) return monitorIds;
        var items = monitored.itemsByMonitor(workspaceId);
        var chosen = targets.among(workspaceId, items.values()).stream()
                .map(ReviewRepositoryTarget::repositoryItemId)
                .collect(Collectors.toUnmodifiableSet());
        return monitorIds.stream()
                .filter(monitor -> {
                    Long item = items.get(monitor);
                    return item != null && chosen.contains(item);
                })
                .collect(Collectors.toUnmodifiableSet());
    }
}
