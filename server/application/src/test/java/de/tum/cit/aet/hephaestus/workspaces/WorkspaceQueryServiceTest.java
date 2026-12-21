package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceListItemDTO;
import de.tum.cit.aet.hephaestus.workspaces.instance.PublicActivityPolicy;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceConnectionSummaries;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSourceConnection;
import java.time.Instant;
import java.util.List;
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
