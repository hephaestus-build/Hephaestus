package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class EmergencyAccessService {
    private final WorkspaceRepository workspaces;
    private final AccountRoleHold accounts;
    private final EmergencyAccessRepository access;
    private final Clock clock;

    @Transactional
    public Instant start(long workspaceId, String reason) {
        var workspace = target(workspaceId);
        long admin = CurrentAccount.requireId();
        if (!SecurityUtils.isSuperAdmin() || accounts.hold(admin) != AccountRoleHold.HeldRole.INSTANCE_ADMIN) {
            throw new EntityNotFoundException("Workspace", workspaceId);
        }
        var now = clock.instant();
        var grant = new EmergencyAccess(workspace, admin, reason, now);
        endGrants(workspaceId, admin, now);
        return access.save(grant).getExpiresAt();
    }

    @Transactional
    public void end(long workspaceId) {
        target(workspaceId);
        endGrants(workspaceId, CurrentAccount.requireId(), clock.instant());
    }

    private Workspace target(long workspaceId) {
        return workspaces
                .findByIdForUpdate(workspaceId)
                .filter(workspace -> !workspace.isPersonal())
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
    }

    private void endGrants(long workspaceId, long admin, Instant now) {
        access.findByWorkspaceIdAndInstanceAdminIdAndEndedAtIsNullOrderById(workspaceId, admin)
                .forEach(grant -> grant.end(now));
    }
}
