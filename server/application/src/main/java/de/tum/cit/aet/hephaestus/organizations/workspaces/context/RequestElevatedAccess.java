package de.tum.cit.aet.hephaestus.organizations.workspaces.context;

import de.tum.cit.aet.hephaestus.accounts.contract.ElevatedAccess;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
class RequestElevatedAccess implements ElevatedAccess {
    @Override
    public @Nullable Long grantId(long workspaceId) {
        return WorkspaceElevationContext.grant(workspaceId).orElse(null);
    }
}
