package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.people.People.AccountView;
import de.tum.cit.aet.hephaestus.platform.counts.ShownCount;
import de.tum.cit.aet.hephaestus.platform.counts.SmallCounts;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository.MemberCount;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository.WorkspaceOwner;
import de.tum.cit.aet.hephaestus.workspaces.dto.AdminWorkspaceViewDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Cross-tenant metadata reads require {@link WorkspaceAgnostic}; {@link WorkspaceAdminController} enforces app_admin authority. */
@Service
@WorkspaceAgnostic("Instance-admin overview lists every workspace across tenants (metadata only)")
public class WorkspaceAdminService {

    private final WorkspaceRepository workspaceRepository;
    private final MembershipRepository membershipRepository;
    private final ConnectedProvider provider;
    private final People accounts;
    private final MembershipService membership;
    private final AccountReferenceService accountReferences;

    public WorkspaceAdminService(
            WorkspaceRepository workspaceRepository,
            MembershipRepository membershipRepository,
            ConnectedProvider provider,
            People accounts,
            MembershipService membership,
            AccountReferenceService accountReferences) {
        this.workspaceRepository = workspaceRepository;
        this.membershipRepository = membershipRepository;
        this.provider = provider;
        this.accounts = accounts;
        this.membership = membership;
        this.accountReferences = accountReferences;
    }

    @Transactional(readOnly = true)
    public List<AdminWorkspaceViewDTO> listAll() {
        var teams = workspaceRepository.findAllByKind(WorkspaceKind.TEAM);
        var listings = provider.findAll(teams.stream().map(Workspace::getId).toList());
        var owners = actingOwners();
        var members = membershipRepository.countViewableMembersOfTeamWorkspaces().stream()
                .collect(Collectors.toMap(MemberCount::workspaceId, MemberCount::members));
        return teams.stream()
                .map(ws -> toView(
                        ws,
                        Objects.requireNonNull(listings.get(ws.getId())).kind(),
                        owners.get(ws.getId()),
                        memberCount(members.getOrDefault(ws.getId(), 0L))))
                .toList();
    }

    @Transactional(readOnly = true)
    @WorkspaceAgnostic("Instance administration reads metadata for a team workspace by id")
    public Optional<AdminWorkspaceViewDTO> find(long id) {
        return workspaceRepository
                .findById(id)
                .filter(workspace -> workspace.getKind() == WorkspaceKind.TEAM)
                .map(workspace -> {
                    var providerKind = provider.find(id)
                            .map(ConnectedProvider.Provider::kind)
                            .orElse(null);
                    var owner = membershipRepository.findOwnerAccountIds(id).stream()
                            .findFirst()
                            .flatMap(accounts::find)
                            .orElse(null);
                    return toView(workspace, providerKind, owner, null);
                });
    }

    @Transactional(readOnly = true)
    public OffsetPageDTO<OwnerCandidateDTO> ownerCandidates(long id, @Nullable String search) {
        var workspace = workspaceRepository
                .findById(id)
                .filter(row -> row.getKind() == WorkspaceKind.TEAM)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", id));
        if (!WorkspaceAdmission.admitsOwnerAppointment(workspace)
                || !membershipRepository.findOwnerAccountIds(id).isEmpty()) {
            return OffsetPageDTO.from(Page.empty());
        }
        var page = membership.listMembers(id, search, null, true, PageRequest.of(0, 20, Sort.by("name")));
        var refs = accountReferences.references(
                id,
                page.stream()
                        .map(member -> Objects.requireNonNull(member.getAccountId()))
                        .toList());
        return OffsetPageDTO.from(page.map(member ->
                new OwnerCandidateDTO(Objects.requireNonNull(refs.get(member.getAccountId())), member.getRole())));
    }

    public record OwnerCandidateDTO(
            @NonNull AccountRefDTO account, @NonNull WorkspaceRole role) {}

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
