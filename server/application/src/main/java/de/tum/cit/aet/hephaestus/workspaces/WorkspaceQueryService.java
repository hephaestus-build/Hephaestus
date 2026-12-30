package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.contract.PublicActivity;
import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceAddress;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceListItemDTO;
import de.tum.cit.aet.hephaestus.workspaces.instance.PublicActivityPolicy;
import de.tum.cit.aet.hephaestus.workspaces.spi.ConnectedProvider;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// Workspace registry lookups span tenants; they must not read data inside a workspace.
@Service
@Transactional(readOnly = true)
@WorkspaceAgnostic("Manages workspaces themselves - operates at admin/registry level")
public class WorkspaceQueryService implements PublicActivity {

    private final WorkspaceRepository workspaceRepository;
    private final MembershipRepository workspaceMembershipRepository;
    private final People accounts;
    private final ConnectedProvider provider;
    private final ModelLinkHosts linkHosts;
    private final PublicActivityPolicy publicActivityPolicy;
    private final WorkspaceAddress addresses;
    private final GitProviderRegistry actors;
    private final AccountIdentityQuery identities;
    private final IdentityProviderLookup providers;

    public WorkspaceQueryService(
            WorkspaceRepository workspaceRepository,
            MembershipRepository workspaceMembershipRepository,
            People accounts,
            ConnectedProvider provider,
            ModelLinkHosts linkHosts,
            PublicActivityPolicy publicActivityPolicy,
            WorkspaceAddress addresses,
            GitProviderRegistry actors,
            AccountIdentityQuery identities,
            IdentityProviderLookup providers) {
        this.actors = actors;
        this.workspaceRepository = workspaceRepository;
        this.workspaceMembershipRepository = workspaceMembershipRepository;
        this.accounts = accounts;
        this.provider = provider;
        this.linkHosts = linkHosts;
        this.publicActivityPolicy = publicActivityPolicy;
        this.addresses = addresses;
        this.identities = identities;
        this.providers = providers;
    }

    public WorkspaceDTO createdWorkspace(long workspaceId) {
        return toWorkspaceDTO(workspaceRepository.findById(workspaceId).orElseThrow());
    }

    public WorkspaceDTO toWorkspaceDTO(Workspace workspace) {
        var context = WorkspaceContextHolder.getContext();
        var sources = provider.activeSources(workspace.getId());
        boolean current = context != null && context.id() == workspace.getId().longValue();
        return WorkspaceDTO.from(
                workspace,
                sources.size() == 1 ? sources.getFirst() : null,
                addresses.of(workspace.getWorkspaceSlug()),
                MembershipByLink.membersFollowProviderRoster(workspace, sources),
                current && CurrentScmIdentityHolder.getUserId().isPresent(),
                current ? ownActivitySources(sources) : List.of());
    }

    private List<String> ownActivitySources(List<ConnectedProvider.Provider> sources) {
        var ids = CurrentScmIdentityHolder.getAccountActorIds();
        if (sources.isEmpty() || ids.isEmpty()) return List.of();
        var members = actors.actors(ids).values();
        return sources.stream()
                .filter(source -> members.stream().filter(source::matches).count() == 1)
                .map(source -> Long.toString(source.connectionId()))
                .toList();
    }

    /**
     * Builds {@link WorkspaceListItemDTO}s for every workspace accessible to the current
     * authenticated user.
     */
    public List<WorkspaceListItemDTO> findAccessibleWorkspaceListItems() {
        boolean publicActivityAllowed = publicActivityPolicy.allowed();
        var account = SecurityUtils.getCurrentAccountId();
        var listed = account.map(workspaceMembershipRepository::findListedByAccountId)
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
        var listings = provider.findAll(workspaceIds);
        var teams = listings.values().stream()
                        .anyMatch(listing -> !listing.teamSources().isEmpty())
                ? linkedTeams(account.orElseThrow())
                : Set.<Team>of();
        return workspaces.stream()
                .sorted(Comparator.comparing(WorkspaceListData::displayName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(WorkspaceListData::workspaceSlug, String.CASE_INSENSITIVE_ORDER))
                .map(workspace -> {
                    var listing = Optional.ofNullable(listings.get(workspace.id()));
                    return WorkspaceListItemDTO.from(
                            workspace,
                            addresses.of(workspace.workspaceSlug()),
                            publicActivityAllowed,
                            onlyOwned.contains(workspace.id()),
                            listing.map(ConnectedProvider.Listing::linkHosts)
                                    .map(linkHosts::withInstanceHosts)
                                    .orElse(Set.of()),
                            listing.map(ConnectedProvider.Listing::sites).orElse(List.of()),
                            listing.map(ConnectedProvider.Listing::activitySources)
                                    .orElse(List.of()),
                            listing.stream()
                                    .flatMap(value -> value.teamSources().stream())
                                    .filter(source -> teams.contains(
                                            new Team(source.kind().name(), source.origin(), source.teamId())))
                                    .sorted(Comparator.comparingLong(ConnectedProvider.TeamSource::connectionId))
                                    .<ProviderReference>map(source -> ProviderReference.Origin.connection(
                                                    source.connectionId(), source.kind(), source.origin())
                                            .tool(source.teamName(), false))
                                    .toList());
                })
                .toList();
    }

    private record Team(String provider, String origin, String team) {}

    // A verified account link can name the connection. It grants no access to the work inside it.
    private Set<Team> linkedTeams(long accountId) {
        if (accounts.find(accountId).filter(People.AccountView::active).isEmpty()) return Set.of();
        var links = identities.activeLinksForAccount(accountId);
        var instances = providers.requireByIds(links.stream()
                .map(AccountIdentityQuery.IdentityView::providerId)
                .collect(Collectors.toSet()));
        return links.stream()
                .filter(link -> !link.providerUserKey().isBlank())
                .flatMap(link -> {
                    var instance = instances.get(link.providerId());
                    if (instance == null) return Stream.empty();
                    return instance
                            .address()
                            .flatMap(ScmOrigin::serverUrl)
                            .map(origin -> new Team(instance.type().name(), origin, link.providerTeamId()))
                            .stream();
                })
                .collect(Collectors.toSet());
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

    @Override
    public Optional<Published> published(String slug) {
        var workspace = workspaceRepository.findPublicActivityWorkspace(slug);
        if (!publicActivityPolicy.allowed()) {
            return Optional.empty();
        }
        return workspace.map(selected -> new Published(
                selected.getId(),
                selected.getDisplayName(),
                selected.isPublicActivityContributorsWithoutAccount(),
                selected.isPublicActivitySearchEngines()));
    }

    public @Nullable IdentityProviderType scmProviderType(Workspace workspace) {
        var sources = provider.activeSources(workspace.getId());
        return sources.size() == 1 ? sources.getFirst().kind().scmProviderType() : null;
    }

    /**
     * List all active workspaces.
     *
     * @return list of workspaces that are active
     */
    public List<Workspace> findAll() {
        return workspaceRepository.findByStatus(Workspace.WorkspaceStatus.ACTIVE);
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
