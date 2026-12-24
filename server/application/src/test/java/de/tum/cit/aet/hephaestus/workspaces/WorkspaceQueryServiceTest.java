package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.addresses.PublicWorkspaceHostProperties;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceListItemDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceProvidersDTO.AvailableWorkspaceProviderDTO;
import de.tum.cit.aet.hephaestus.workspaces.instance.PublicActivityPolicy;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceConnectionSummaries;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAvailability;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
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
    private AccountDirectory accounts;

    @Mock
    private WorkspaceSourceConnection sourceConnection;

    @Mock
    private WorkspaceConnectionSummaries connectionSummaries;

    @Mock
    private PublicActivityPolicy publicActivityPolicy;

    private WorkspaceQueryService newService(WorkspaceProviderAvailability... providers) {
        return new WorkspaceQueryService(
                workspaceRepository,
                workspaceMembershipRepository,
                accounts,
                sourceConnection,
                connectionSummaries,
                new ModelLinkHosts(
                        connectionSummaries, "http://localhost:4200", new PublicWorkspaceHostProperties(false, "")),
                publicActivityPolicy,
                new WorkspaceProperties(false, null, false, null, WorkspaceProperties.CreationPolicy.ADMIN_ONLY),
                "http://localhost:4200",
                List.of(providers));
    }

    private static WorkspaceProviderAvailability provider(IntegrationKind kind, @Nullable String setupUrl) {
        return new WorkspaceProviderAvailability() {
            @Override
            public IntegrationKind kind() {
                return kind;
            }

            @Override
            public Optional<String> hintUrl() {
                return Optional.ofNullable(setupUrl);
            }
        };
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void messagesAndWorkspaceListingsAllowOnlyThisWorkspacesConnectionsAndTheInstance() {
        var local = new ModelLinkHosts(
                connectionSummaries,
                "https://App.example.org:8443",
                new PublicWorkspaceHostProperties(true, "app.example.org"));
        var listing = new WorkspaceConnectionSummaries.Listing(null, Set.of("docs.example.org"));
        when(connectionSummaries.listings(Set.of(1L))).thenReturn(Map.of(1L, listing));
        when(connectionSummaries.listings(Set.of(2L)))
                .thenReturn(Map.of(2L, new WorkspaceConnectionSummaries.Listing(null, Set.of())));

        assertThat(local.forWorkspace(1L))
                .isEqualTo(local.withInstanceHosts(listing.providerHosts()))
                .containsExactlyInAnyOrder("app.example.org", ".app.example.org", "docs.example.org");
        assertThat(local.forWorkspace(2L)).containsExactlyInAnyOrder("app.example.org", ".app.example.org");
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
                .thenReturn(
                        List.of(listData(workspace(1L, "a", "A", false)), listData(workspace(2L, "b", "B", false))));
        when(connectionSummaries.listings(List.of(1L, 2L)))
                .thenReturn(Map.of(
                        1L,
                        new WorkspaceConnectionSummaries.Listing(IntegrationKind.GITHUB, Set.of("github.com")),
                        2L,
                        new WorkspaceConnectionSummaries.Listing(null, Set.of())));

        assertThat(newService().findAccessibleWorkspaceListItems())
                .extracting(WorkspaceListItemDTO::linkHosts, WorkspaceListItemDTO::onlyOwner)
                .containsExactly(tuple(Set.of("localhost", "github.com"), true), tuple(Set.of("localhost"), false));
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

    private static AccountDirectory.AccountView account(long id, Account.Status status) {
        return new AccountDirectory.AccountView(id, status, "Account " + id, null, null, true);
    }

    @Test
    void disabledWorkspaceHostsDoNotAuthorizeSubdomains() {
        var local = new ModelLinkHosts(
                connectionSummaries, "https://app.example.org", new PublicWorkspaceHostProperties(false, ""));
        assertThat(local.withInstanceHosts(Set.of())).containsExactly("app.example.org");
    }

    @Test
    void shouldListEachProviderThatIsAvailableAndLeaveOutTheOthers() {
        var service = newService(
                provider(IntegrationKind.GITLAB, "https://gitlab.example.org"),
                provider(IntegrationKind.GITHUB, "https://github.com/apps/hephaestus/installations/new"));

        assertThat(service.getAvailableProviders().available())
                .containsExactly(
                        new AvailableWorkspaceProviderDTO(
                                IntegrationKind.GITHUB, "https://github.com/apps/hephaestus/installations/new"),
                        new AvailableWorkspaceProviderDTO(IntegrationKind.GITLAB, "https://gitlab.example.org"));
        assertThat(newService(provider(IntegrationKind.GITHUB, null), provider(IntegrationKind.GITLAB, " "))
                        .getAvailableProviders()
                        .available())
                .isEmpty();
    }

    @Test
    void shouldNameTheProviderOfTheActiveConnection() {
        Workspace workspace = workspace(1L, "gh-space", "GitHub Workspace", false);
        when(sourceConnection.activeKind(1L)).thenReturn(Optional.of(IntegrationKind.GITLAB));

        assertThat(newService().scmProviderType(workspace)).isEqualTo(IdentityProviderType.GITLAB);
    }

    @Test
    void shouldNameNoProviderWithoutAnActiveConnection() {
        Workspace workspace = workspace(1L, "gh-space", "GitHub Workspace", false);
        when(sourceConnection.activeKind(1L)).thenReturn(Optional.empty());

        assertThat(newService().scmProviderType(workspace)).isNull();
    }

    @Test
    void shouldPublishPublicActivityOnlyWhenTheInstanceAllowsItAndAnActiveWorkspaceTurnedItOn() {
        Workspace enabled = workspace(1L, "open", "Open", true);
        Workspace off = workspace(2L, "off", "Off", false);
        Workspace suspended = workspace(3L, "suspended", "Suspended", true);
        suspended.suspend();

        assertThat(publishes(enabled, true)).isTrue();
        assertThat(publishes(enabled, false)).isFalse();
        assertThat(publishes(off, true)).isFalse();
        assertThat(publishes(suspended, true)).isFalse();
    }

    private boolean publishes(Workspace workspace, boolean instanceAllows) {
        return WorkspaceListItemDTO.from(
                        listData(workspace),
                        null,
                        "/w/" + workspace.getWorkspaceSlug(),
                        instanceAllows,
                        false,
                        Set.of())
                .publishesPublicActivity();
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
                workspace.getFeatures().getPracticesEnabled(),
                workspace.getPublicActivityEnabled());
    }

    private Workspace workspace(Long id, String slug, String displayName, boolean publiclyViewable) {
        Workspace workspace = new Workspace();
        workspace.setId(id);
        workspace.setWorkspaceSlug(slug);
        workspace.setDisplayName(displayName);
        workspace.setAccountLogin(slug);
        workspace.setPublicActivityEnabled(publiclyViewable);
        workspace.resume();
        return workspace;
    }
}
