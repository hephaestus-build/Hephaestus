package de.tum.cit.aet.hephaestus.integration.scm.gitlab.connect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.identity.GitLabWorkspaceInstance;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionStrategy.InitiateRequest;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace.GitLabPreflightService;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace.GitLabWebhookService;
import de.tum.cit.aet.hephaestus.integration.scm.workspace.ScmWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

// A GitLab PAT has no provider uninstall event; disconnect must erase the mirrored content.
class GitLabConnectionStrategyTest extends BaseUnitTest {

    @Mock
    private GitLabWebhookService webhookService;

    @Mock
    private ScmWorkspaceContentEraser contentEraser;

    @Mock
    private ConnectionQueries connections;

    @Mock
    private WorkspaceProviderAccounts accounts;

    @Mock
    private GitLabWorkspaceInstance instance;

    @Mock
    private GitLabPreflightService preflight;

    @InjectMocks
    private GitLabConnectionStrategy strategy;

    @Test
    void shouldKeepProjectExclusionsThatChangedAfterTheTokenCheck() {
        String origin = "https://gitlab.example.test";
        var config = new ConnectionConfig.GitLabConfig(
                origin, 42L, 99L, Set.of("issues"), new ConnectionConfig.GitLabTokenMetadata(null, Instant.EPOCH));
        when(instance.require(null)).thenReturn(origin);
        when(connections.findReferenced(new IntegrationRef(IntegrationKind.GITLAB, 11L, origin)))
                .thenReturn(Optional.of(new ConnectionQueries.ConnectionView(
                        7L, IntegrationKind.GITLAB, IntegrationState.UNINSTALLED, config, origin, null)));
        when(accounts.providerAccount(11L))
                .thenReturn(Optional.of(new WorkspaceProviderAccounts.ProviderAccount("group", null)));
        when(preflight.resolveAccountId("fresh", origin, "group")).thenReturn(42L);

        var reconnect = strategy.initiate(
                new InitiateRequest(11L, IntegrationKind.GITLAB, Map.of("personalAccessToken", "fresh"), 3L));

        assertThat(reconnect.instanceKey()).isEqualTo(origin);
        assertThat(reconnect.credentials()).isEqualTo(new BearerToken("fresh", null));
        var stopped = new ConnectionConfig.GitLabProjectExclusions(Set.of(21L), Map.of());
        var locked = config.withProjectExclusions(stopped);
        assertThat(locked.updatedBy(reconnect.reconfigure()))
                .isEqualTo(new ConnectionConfig.GitLabConfig(origin, 42L, null, Set.of("issues"), null, stopped));
        assertThatThrownBy(() ->
                        reconnect.reconfigure().apply(new ConnectionConfig.GitHubPatConfig(null, origin, Set.of())))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void eraseLocalData_erasesTheScmMirrorWithoutCallingGitLab() {
        strategy.eraseLocalData(new IntegrationRef(IntegrationKind.GITLAB, 11L, "group-99", 7L));

        verify(contentEraser).eraseWorkspaceScmMirror(11L);
        verifyNoInteractions(webhookService);
    }
}
