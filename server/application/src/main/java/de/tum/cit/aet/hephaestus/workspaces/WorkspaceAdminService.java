package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.counts.ShownCount;
import de.tum.cit.aet.hephaestus.platform.counts.SmallCounts;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.dto.AdminWorkspaceViewDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Cross-tenant metadata reads require {@link WorkspaceAgnostic}; {@link WorkspaceAdminController} enforces app_admin authority. */
@Service
@WorkspaceAgnostic("Instance-admin overview lists every workspace across tenants (metadata only)")
public class WorkspaceAdminService {

    private final WorkspaceRepository workspaceRepository;
    private final MembershipRepository membershipRepository;
    private final WorkspaceSourceConnection sourceConnection;
    private final AccountDirectory accounts;

    public WorkspaceAdminService(
            WorkspaceRepository workspaceRepository,
            MembershipRepository membershipRepository,
            WorkspaceSourceConnection sourceConnection,
            AccountDirectory accounts) {
        this.workspaceRepository = workspaceRepository;
        this.membershipRepository = membershipRepository;
        this.sourceConnection = sourceConnection;
        this.accounts = accounts;
    }

    @Transactional(readOnly = true)
    public List<AdminWorkspaceViewDTO> listAll() {
        return workspaceRepository.findAllByKind(WorkspaceKind.TEAM).stream()
                .map(this::toView)
                .toList();
    }

    /**
     * The members the workspace's member list shows, from 5. An instance admin cannot open that list in a workspace
     * that is not active, so a small count there would name nobody yet tell about few people.
     */
    private @Nullable ShownCount memberCount(Workspace ws) {
        return SmallCounts.count(Math.toIntExact(membershipRepository.countViewableMembers(ws.getId())));
    }

    private AdminWorkspaceViewDTO toView(Workspace ws) {
        IdentityProviderType providerType = sourceConnection
                .activeKind(ws.getId())
                .map(IntegrationKind::scmProviderType)
                .orElse(null);
        var ownerIds = membershipRepository.findAccountIdsByWorkspaceIdAndRole(ws.getId(), WorkspaceRole.OWNER);
        var owner = ownerIds.stream().findFirst().flatMap(accounts::find).orElse(null);
        return new AdminWorkspaceViewDTO(
                ws.getId(),
                ws.getWorkspaceSlug(),
                ws.getDisplayName(),
                ws.getStatus(),
                ws.getAccountLogin(),
                providerType,
                owner != null ? owner.displayName() : null,
                !ownerIds.isEmpty(),
                memberCount(ws),
                ws.getCreatedAt());
    }
}
