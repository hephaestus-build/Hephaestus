package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.addresses.WorkspaceAddresses;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceListItemDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceProvidersDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceProvidersDTO.AvailableWorkspaceProviderDTO;
import de.tum.cit.aet.hephaestus.workspaces.instance.PublicActivityPolicy;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceConnectionSummaries;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAvailability;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// Workspace registry lookups span tenants; they must not read data inside a workspace.
@Service
@Transactional(readOnly = true)
@WorkspaceAgnostic("Manages workspaces themselves - operates at admin/registry level")
public class WorkspaceQueryService {

    private final WorkspaceRepository workspaceRepository;
    private final MembershipRepository workspaceMembershipRepository;
    private final People accounts;
    private final WorkspaceSourceConnection sourceConnection;
    private final WorkspaceConnectionSummaries connectionSummaries;
    private final ModelLinkHosts linkHosts;
    private final PublicActivityPolicy publicActivityPolicy;

    private final List<WorkspaceProviderAvailability> providerAvailability;

    private final WorkspaceProperties workspaceProperties;
    private final String webappUrl;

    public WorkspaceQueryService(
            WorkspaceRepository workspaceRepository,
            MembershipRepository workspaceMembershipRepository,
            People accounts,
            WorkspaceSourceConnection sourceConnection,
            WorkspaceConnectionSummaries connectionSummaries,
            ModelLinkHosts linkHosts,
            PublicActivityPolicy publicActivityPolicy,
            WorkspaceProperties workspaceProperties,
            @Value("${hephaestus.webapp.url}") String webappUrl,
            List<WorkspaceProviderAvailability> providerAvailability) {
        this.workspaceRepository = workspaceRepository;
        this.workspaceMembershipRepository = workspaceMembershipRepository;
        this.accounts = accounts;
        this.sourceConnection = sourceConnection;
        this.connectionSummaries = connectionSummaries;
        this.linkHosts = linkHosts;
        this.publicActivityPolicy = publicActivityPolicy;
        this.workspaceProperties = workspaceProperties;
        this.webappUrl = webappUrl;
        this.providerAvailability = List.copyOf(providerAvailability);
    }

    public WorkspaceDTO createdWorkspace(long workspaceId) {
        return toWorkspaceDTO(workspaceRepository.findById(workspaceId).orElseThrow());
    }

    public WorkspaceDTO toWorkspaceDTO(Workspace workspace) {
        return WorkspaceDTO.from(
                workspace,
                sourceConnection.activeInstance(workspace.getId()).orElse(null),
                workspaceAddress(workspace.getWorkspaceSlug()));
    }

    private String workspaceAddress(String slug) {
        return WorkspaceAddresses.of(webappUrl, slug);
    }

    /**
     * Builds {@link WorkspaceListItemDTO}s for every workspace accessible to the current
     * authenticated user.
     */
    public List<WorkspaceListItemDTO> findAccessibleWorkspaceListItems() {
        boolean publicActivityAllowed = publicActivityPolicy.allowed();
        var listed = SecurityUtils.getCurrentAccountId()
                .map(workspaceMembershipRepository::findListedByAccountId)
                .orElseGet(List::of);
        if (listed.isEmpty()) return List.of();
        var withAnotherActiveOwner = withActiveOwner(listed.stream()
                .map(row -> new WorkspaceOwner(row.workspaceId(), row.otherOwnerAccountId()))
                .toList());
        var onlyOwned = listed.stream()
                .filter(row -> row.role() == Membership.WorkspaceRole.OWNER)
                .map(WorkspaceListData.Listed::workspaceId)
                .filter(id -> !withAnotherActiveOwner.contains(id))
                .collect(Collectors.toSet());
        var workspaces = workspaceRepository.findListDataByIds(listed.stream()
                .map(WorkspaceListData.Listed::workspaceId)
                .distinct()
                .toList());
        var workspaceIds = workspaces.stream().map(WorkspaceListData::id).toList();
        var listings = connectionSummaries.listings(workspaceIds);
        return workspaces.stream()
                .sorted(Comparator.comparing(WorkspaceListData::displayName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(WorkspaceListData::workspaceSlug, String.CASE_INSENSITIVE_ORDER))
                .map(workspace -> {
                    var listing = Optional.ofNullable(listings.get(workspace.id()));
                    return WorkspaceListItemDTO.from(
                            workspace,
                            listing.map(WorkspaceConnectionSummaries.Listing::sourceKind)
                                    .map(IntegrationKind::scmProviderType)
                                    .orElse(null),
                            workspaceAddress(workspace.workspaceSlug()),
                            publicActivityAllowed,
                            onlyOwned.contains(workspace.id()),
                            listing.map(WorkspaceConnectionSummaries.Listing::providerHosts)
                                    .map(linkHosts::withInstanceHosts)
                                    .orElse(Set.of()));
                })
                .toList();
    }

    /** How many team workspaces, closed ones left out, no active account owns. */
    public long countWithoutActiveOwner() {
        var owners = workspaceRepository.findOwnersOfOpenTeamWorkspaces();
        var owned = withActiveOwner(owners);
        return owners.stream()
                .map(WorkspaceOwner::workspaceId)
                .filter(id -> !owned.contains(id))
                .distinct()
                .count();
    }

    /** The workspaces with at least one of these owners active. Accounts owns that state, so its directory answers. */
    private Set<Long> withActiveOwner(List<WorkspaceOwner> owners) {
        var views = accounts.findAll(owners.stream()
                .flatMap(owner -> Stream.ofNullable(owner.accountId()))
                .collect(Collectors.toSet()));
        return owners.stream()
                .filter(owner -> {
                    var view = owner.accountId() == null ? null : views.get(owner.accountId());
                    return view != null && view.active();
                })
                .map(WorkspaceOwner::workspaceId)
                .collect(Collectors.toSet());
    }

    public @Nullable IdentityProviderType scmProviderType(Workspace workspace) {
        return sourceConnection
                .activeKind(workspace.getId())
                .map(IntegrationKind::scmProviderType)
                .orElse(null);
    }

    /** The providers that a new workspace can start with, in a stable order. */
    public WorkspaceProvidersDTO getAvailableProviders() {
        var available = providerAvailability.stream()
                .sorted(Comparator.comparing(WorkspaceProviderAvailability::kind))
                .flatMap(provider -> provider
                        .setupUrl()
                        .filter(url -> !url.isBlank())
                        .map(url -> new AvailableWorkspaceProviderDTO(provider.kind(), url))
                        .stream())
                .toList();
        return new WorkspaceProvidersDTO(available, workspaceProperties.creationPolicy());
    }

    /**
     * List all active workspaces.
     *
     * @return list of workspaces that are active
     */
    public List<Workspace> findAll() {
        return workspaceRepository.findByStatus(Workspace.WorkspaceStatus.ACTIVE);
    }

    public List<Long> findActiveIds() {
        return workspaceRepository.findIdsByStatus(Workspace.WorkspaceStatus.ACTIVE);
    }

    /**
     * Find a workspace by its slug.
     *
     * @param slug the workspace slug
     * @return the workspace if found
     */
    public Optional<Workspace> findBySlug(String slug) {
        return workspaceRepository.findByWorkspaceSlug(slug);
    }
}
