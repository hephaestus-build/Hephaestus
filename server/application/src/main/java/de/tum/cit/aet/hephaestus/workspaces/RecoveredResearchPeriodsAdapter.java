package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RecoveredResearchPeriods;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RecoveredResearchPeriodsAdapter implements RecoveredResearchPeriods {
    private final WorkspaceRepository workspaces;

    @Override
    public void reserveThrough(long workspaceId, LocalDate releasedOn) {
        workspaces.reserveResearchDays(workspaceId, releasedOn.plusDays(1));
    }

    @Override
    public boolean blocksExport(long workspaceId) {
        return workspaces.hasRecoveredResearchPeriods(workspaceId);
    }
}
