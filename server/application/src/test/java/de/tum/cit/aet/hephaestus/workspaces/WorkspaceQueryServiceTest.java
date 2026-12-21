package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.addresses.PublicWorkspaceHostProperties;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceListItemDTO;
import de.tum.cit.aet.hephaestus.workspaces.instance.PublicActivityPolicy;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceConnectionSummaries;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.security.core.context.SecurityContextHolder;

class WorkspaceQueryServiceTest extends BaseUnitTest {

    @Mock
    private WorkspaceRepository workspaceRepository;

    @Mock
    private MembershipRepository workspaceMembershipRepository;

    @Mock
    private WorkspaceSourceConnection sourceConnection;

    @Mock
    private WorkspaceConnectionSummaries connectionSummaries;

    @Mock
    private PublicActivityPolicy publicActivityPolicy;

    private WorkspaceQueryService newService() {
        return new WorkspaceQueryService(
                workspaceRepository,
                workspaceMembershipRepository,
                sourceConnection,
                connectionSummaries,
                new ModelLinkHosts(
                        connectionSummaries, "http://localhost:4200", new PublicWorkspaceHostProperties(false, "")),
                publicActivityPolicy,
                new WorkspaceProperties(false, null, false, null, WorkspaceProperties.CreationPolicy.ADMIN_ONLY),
                "http://localhost:4200",
                List.of());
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
    void disabledWorkspaceHostsDoNotAuthorizeSubdomains() {
        var local = new ModelLinkHosts(
                connectionSummaries, "https://app.example.org", new PublicWorkspaceHostProperties(false, ""));
        assertThat(local.withInstanceHosts(Set.of())).containsExactly("app.example.org");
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
                        new WorkspaceListData(
                                workspace.getId(),
                                workspace.getWorkspaceSlug(),
                                workspace.getDisplayName(),
                                workspace.getStatus(),
                                workspace.getClosingAt(),
                                workspace.getEraseAfter(),
                                workspace.getAccountLogin(),
                                Instant.EPOCH,
                                workspace.getFeatures().getPracticesEnabled(),
                                workspace.getPublicActivityEnabled()),
                        null,
                        "/w/" + workspace.getWorkspaceSlug(),
                        instanceAllows,
                        Set.of())
                .publishesPublicActivity();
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
