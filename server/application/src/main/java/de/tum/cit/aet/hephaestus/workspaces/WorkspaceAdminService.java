package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory.AccountView;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.counts.ShownCount;
import de.tum.cit.aet.hephaestus.platform.counts.SmallCounts;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository.MemberCount;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository.WorkspaceOwner;
import de.tum.cit.aet.hephaestus.workspaces.dto.AdminWorkspaceViewDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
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
        var teams = workspaceRepository.findAllByKind(WorkspaceKind.TEAM);
        var sources = sourceConnection.activeKinds(
                teams.stream().map(Workspace::getId).toList());
        var owners = actingOwners();
        var members = membershipRepository.countViewableMembersOfTeamWorkspaces().stream()
                .collect(Collectors.toMap(MemberCount::workspaceId, MemberCount::members));
        return teams.stream()
                .map(ws -> toView(
                        ws,
                        sources.get(ws.getId()),
                        owners.get(ws.getId()),
                        memberCount(members.getOrDefault(ws.getId(), 0L))))
                .toList();
    }

    /** By workspace ID, the longest-standing owner whose account is active, so who can act as an owner. */
    private Map<Long, AccountView> actingOwners() {
        var owners = membershipRepository.findOwnersOfTeamWorkspaces();
        var people =
                accounts.findAll(owners.stream().map(WorkspaceOwner::accountId).collect(Collectors.toSet()));
        var acting = new HashMap<Long, AccountView>();
        for (var owner : owners) {
            var person = people.get(owner.accountId());
            if (person != null && person.active()) acting.putIfAbsent(owner.workspaceId(), person);
        }
        return acting;
    }

    /**
     * The members the workspace's member list shows: zero is shown, one to four are withheld. An instance admin cannot
     * open that list in most workspaces that are not active, so a small count there would tell about few people whom
     * the admin cannot see.
     */
    private static @Nullable ShownCount memberCount(long members) {
        return SmallCounts.count(Math.toIntExact(members));
    }

    private static AdminWorkspaceViewDTO toView(
            Workspace ws,
            @Nullable IntegrationKind source,
            @Nullable AccountView owner,
            @Nullable ShownCount memberCount) {
        return new AdminWorkspaceViewDTO(
                ws.getId(),
                ws.getWorkspaceSlug(),
                ws.getDisplayName(),
                ws.getStatus(),
                ws.getClosingAt(),
                ws.getAccountLogin(),
                source != null ? source.scmProviderType() : null,
                owner != null ? owner.displayName() : null,
                owner != null,
                memberCount,
                ws.getCreatedAt());
    }
}
