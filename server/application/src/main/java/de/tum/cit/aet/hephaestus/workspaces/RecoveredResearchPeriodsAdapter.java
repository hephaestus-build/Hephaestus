package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RecoveredResearchPeriods;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RecoveredResearchPeriodsAdapter implements RecoveredResearchPeriods {
    private final WorkspaceRepository workspaces;

    @Override
    public List<Period> all() {
        return workspaces.findRecoveredResearchPeriods().stream()
                .map(row -> new Period(row.getWorkspaceId(), row.getFirstDay(), row.getUntilDay()))
                .toList();
    }

    @Override
    public boolean release(long workspaceId, @Nullable LocalDate first, LocalDate until) {
        return workspaces.releaseResearchDays(workspaceId, first, until) == 1;
    }

    @Override
    public void reserve(long workspaceId, @Nullable LocalDate first, LocalDate until) {
        workspaces.reserveResearchDays(workspaceId, first, until);
    }

    @Override
    public boolean overlaps(long workspaceId, LocalDate first, LocalDate until) {
        return workspaces.overlapsRecoveredResearchPeriods(workspaceId, first, until);
    }
}
