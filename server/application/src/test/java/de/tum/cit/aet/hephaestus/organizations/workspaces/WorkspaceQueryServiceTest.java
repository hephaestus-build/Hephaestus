package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.people.People;
import de.tum.cit.aet.hephaestus.accounts.identities.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.WorkspaceListItemDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class WorkspaceQueryServiceTest extends BaseUnitTest {

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private MembershipRepository workspaceMembershipRepository;

    @Mock
    private People accounts;

    @Mock
    private ConnectedProvider provider;

    @Mock
    private AccountIdentityQuery identities;

    @Mock
    private IdentityProviderLookup providers;

    private WorkspaceQueryService newService() {
        return new WorkspaceQueryService(
                workspaceRepository,
                workspaceMembershipRepository,
                accounts,
                provider,
                new ModelLinkHosts(provider, "http://localhost:4200"),
                slug -> "http://localhost:4200/w/" + slug,
                identities,
                providers);
    }

    @Test
    void shouldEnablePersonalScmRoutesOnlyForTheWorkspaceWithTheVerifiedActor() {
        var mine = workspace(220L, "mine", "My workspace");
        var other = workspace(221L, "other", "Other workspace");
        var service = newService();
        try {
            WorkspaceContextHolder.setContext(WorkspaceContext.fromWorkspace(mine, Set.of(), null));
            assertThat(service.toWorkspaceDTO(mine).hasScmIdentity()).isFalse();
            CurrentScmIdentityHolder.set(
                    17L,
                    List.of(new GitProviderRegistry.ActorProfile(
                            17L, 1L, "GITHUB", "https://github.com", "7", "sam", "Sam", true)));
            assertThat(service.toWorkspaceDTO(mine).hasScmIdentity()).isTrue();
            assertThat(service.toWorkspaceDTO(other).hasScmIdentity()).isFalse();
        } finally {
            CurrentScmIdentityHolder.clear();
            WorkspaceContextHolder.clearContext();
        }
    }

    @Test
    void shouldMatchPersonalActivityToOneIdentityOnEachServerEvenWhenNoActorIsSelected() {
        var mine = workspace(220L, "mine", "My workspace");
        var service = newService();
        when(provider.activeSources(220L))
                .thenReturn(List.of(
                        new ConnectedProvider.Provider(21L, IntegrationKind.GITHUB, "https://github.com", false),
                        new ConnectedProvider.Provider(22L, IntegrationKind.GITLAB, "https://lab.example", false),
                        new ConnectedProvider.Provider(23L, IntegrationKind.GITLAB, "https://other.example", false),
                        new ConnectedProvider.Provider(24L, IntegrationKind.GITLAB, "https://lab.example", false)));
        var profiles = List.of(
                new GitProviderRegistry.ActorProfile(17L, 1L, "GITHUB", "https://github.com", "7", "sam", "Sam", true),
                new GitProviderRegistry.ActorProfile(
                        18L, 2L, "GITLAB", "https://lab.example", "8", "sam", "Sam", true));
        try {
            WorkspaceContextHolder.setContext(WorkspaceContext.fromWorkspace(mine, Set.of(), null));
            CurrentScmIdentityHolder.set(null, profiles);
            var result = service.toWorkspaceDTO(mine);
            assertThat(result.hasScmIdentity()).isFalse();
            assertThat(result.ownActivitySources()).containsExactly("21", "22", "24");
            WorkspaceContextHolder.clearContext();
            assertThat(service.toWorkspaceDTO(mine).ownActivitySources()).isEmpty();
        } finally {
            CurrentScmIdentityHolder.clear();
            WorkspaceContextHolder.clearContext();
        }
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void messagesAndWorkspaceListingsAllowOnlyThisWorkspacesConnectionsAndTheInstance() {
        var local = new ModelLinkHosts(provider, "https://App.example.org:8443");
        var listing =
                new ConnectedProvider.Listing(Set.of("docs.example.org"), Set.of(), List.of(), List.of(), List.of());
        when(provider.findAll(Set.of(1L))).thenReturn(Map.of(1L, listing));
        when(provider.findAll(Set.of(2L)))
                .thenReturn(
                        Map.of(2L, new ConnectedProvider.Listing(Set.of(), Set.of(), List.of(), List.of(), List.of())));

        assertThat(local.of(1L))
                .isEqualTo(local.withInstanceHosts(listing.linkHosts()))
                .containsExactlyInAnyOrder("app.example.org", "docs.example.org");
        assertThat(local.of(2L)).containsExactly("app.example.org");
        assertThat(new ModelLinkHosts(provider, "https://bad host").of(2L)).isEmpty();
    }

    @Test
    void shouldListTheInstanceHostWithTheConnectionHostsOfEachWorkspace() {
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("test")
                        .header("alg", "none")
                        .subject("42")
                        .build()));
        when(workspaceMembershipRepository.findListedByAccountId(42L))
                .thenReturn(List.of(
                        new WorkspaceListData.Listed(1L, WorkspaceRole.OWNER, null),
                        new WorkspaceListData.Listed(2L, WorkspaceRole.MEMBER, null)));
        when(workspaceRepository.findListDataByIds(List.of(1L, 2L)))
                .thenReturn(List.of(listData(workspace(1L, "a", "A")), listData(workspace(2L, "b", "B"))));
        when(provider.findAll(List.of(1L, 2L)))
                .thenReturn(Map.of(
                        1L,
                        new ConnectedProvider.Listing(
                                Set.of("github.com"), Set.of(IntegrationKind.GITHUB), List.of(), List.of(), List.of()),
                        2L,
                        new ConnectedProvider.Listing(Set.of(), Set.of(), List.of(), List.of(), List.of())));

        assertThat(newService().findAccessibleWorkspaceListItems())
                .extracting(WorkspaceListItemDTO::linkHosts, WorkspaceListItemDTO::onlyOwner)
                .containsExactly(tuple(Set.of("localhost", "github.com"), true), tuple(Set.of("localhost"), false));
    }

    @Test
    void shouldNameOnlyAnActiveLinkedTeamAtTheExactProviderOrigin() {
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("test")
                        .header("alg", "none")
                        .subject("42")
                        .build()));
        when(workspaceMembershipRepository.findListedByAccountId(42L))
                .thenReturn(List.of(new WorkspaceListData.Listed(1L, WorkspaceRole.MEMBER, null)));
        when(workspaceRepository.findListDataByIds(List.of(1L)))
                .thenReturn(List.of(listData(workspace(1L, "one", "One"))));
        var source =
                new ConnectedProvider.TeamSource(7, IntegrationKind.OUTLINE, "https://docs.example", "red", "Atlas");
        var sources = List.of(
                source,
                new ConnectedProvider.TeamSource(
                        8, IntegrationKind.OUTLINE, "https://docs.example", "blue", "Other team"),
                new ConnectedProvider.TeamSource(
                        9, IntegrationKind.OUTLINE, "https://other.example", "red", "Other team"),
                new ConnectedProvider.TeamSource(
                        10, IntegrationKind.SLACK, "https://docs.example", "red", "Other team"));
        when(provider.findAll(List.of(1L)))
                .thenReturn(
                        Map.of(1L, new ConnectedProvider.Listing(Set.of(), Set.of(), List.of(), List.of(), sources)));
        when(accounts.find(42L))
                .thenReturn(Optional.of(account(42, Account.Status.ACTIVE)))
                .thenReturn(Optional.of(account(42, Account.Status.BLOCKED)));
        when(identities.activeLinksForAccount(42L))
                .thenReturn(List.of(new AccountIdentityQuery.IdentityView(1L, 3L, "user", "red")));
        when(providers.requireByIds(Set.of(3L)))
                .thenReturn(Map.of(
                        3L,
                        new IdentityProviderLookup.Provider(
                                3, IdentityProviderType.OUTLINE, "https://DOCS.example:443/")));
        var service = newService();
        assertThat(service.findAccessibleWorkspaceListItems().getFirst().workSources())
                .containsExactly(ProviderReference.Origin.connection(7, IntegrationKind.OUTLINE, source.origin())
                        .tool("Atlas", false));
        assertThat(service.findAccessibleWorkspaceListItems().getFirst().workSources())
                .isEmpty();
    }

    @Test
    void shouldCountAWorkspaceWithoutAnActiveOwnerOnce() {
        when(workspaceRepository.findOwnersOfOpenTeamWorkspaces())
                .thenReturn(List.of(
                        new WorkspaceOwner(1L, 10L),
                        new WorkspaceOwner(1L, 11L),
                        new WorkspaceOwner(2L, 11L),
                        new WorkspaceOwner(2L, 12L),
                        new WorkspaceOwner(3L, null)));
        when(accounts.findAll(Set.of(10L, 11L, 12L)))
                .thenReturn(Map.of(
                        10L, account(10L, Account.Status.ACTIVE),
                        11L, account(11L, Account.Status.BLOCKED),
                        12L, account(12L, Account.Status.UNCLAIMED)));

        assertThat(newService().countWithoutActiveOwner()).isEqualTo(2);
    }

    private static People.AccountView account(long id, Account.Status status) {
        return new People.AccountView(id, status, "Account " + id, null, null, true);
    }

    @Test
    void shouldNameTheProviderOfTheActiveConnection() {
        Workspace workspace = workspace(1L, "gh-space", "GitHub Workspace");
        when(provider.activeSources(1L))
                .thenReturn(List.of(new ConnectedProvider.Provider(
                        4L, IntegrationKind.GITLAB, "https://gitlab.example.org", false)));

        assertThat(newService().scmProviderType(workspace)).isEqualTo(IdentityProviderType.GITLAB);
    }

    @Test
    void shouldNameNoProviderWithoutAnActiveConnection() {
        Workspace workspace = workspace(1L, "gh-space", "GitHub Workspace");
        when(provider.activeSources(1L)).thenReturn(List.of());

        assertThat(newService().scmProviderType(workspace)).isNull();
    }

    private static WorkspaceListData listData(Workspace workspace) {
        return new WorkspaceListData(
                workspace.getId(),
                workspace.getWorkspaceSlug(),
                workspace.getDisplayName(),
                workspace.getStatus(),
                workspace.getClosingAt(),
                workspace.getEraseAfter(),
                workspace.getDeletionRequestedAt(),
                workspace.getAccountLogin(),
                Instant.EPOCH,
                workspace.getFeatures().getPracticesEnabled());
    }

    private Workspace workspace(Long id, String slug, String displayName) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        workspace.setWorkspaceSlug(slug);
        workspace.setDisplayName(displayName);
        workspace.setAccountLogin(slug);
        workspace.resume();
        return workspace;
    }
}
