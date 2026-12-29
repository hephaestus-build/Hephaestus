package de.tum.cit.aet.hephaestus.workspaces.context;

import de.tum.cit.aet.hephaestus.accounts.contract.ElevatedAccess;
import org.springframework.stereotype.Component;

@Component
class RequestElevatedAccess implements ElevatedAccess {
    @Override
    public boolean reached(long workspaceId) {
        return WorkspaceElevationContext.isElevated(workspaceId);
    }
}
