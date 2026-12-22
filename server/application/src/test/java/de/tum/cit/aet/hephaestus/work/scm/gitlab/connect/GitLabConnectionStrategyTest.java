package de.tum.cit.aet.hephaestus.work.scm.gitlab.connect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionSources;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.connection.GitLabInstance;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.InitiateRequest;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabWebhookService;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabPreflightService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ScmWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

// A GitLab PAT has no provider uninstall event; disconnect must erase the mirrored content.
class GitLabConnectionStrategyTest extends BaseUnitTest {
    private static final String ORIGIN = "https://gitlab.example.test";
    private static final InitiateRequest REQUEST = new InitiateRequest(11L, IntegrationKind.GITLAB, null, "fresh", 3L);

    @Mock
    private GitLabWebhookService webhookService;

    @Mock
    private ScmWorkspaceContentEraser contentEraser;

    @Mock
    private ConnectionSources sources;

    @Mock
    private WorkspaceProviderAccounts accounts;

    @Mock
    private GitLabInstance instance;

    @Mock
    private GitLabPreflightService preflight;

    @InjectMocks
    private GitLabConnectionStrategy strategy;

    @Test
    void shouldReconnectTheDisconnectedGroupWithTheNewToken() {
        when(instance.require(null)).thenReturn(ORIGIN);
        when(sources.findDisconnectedGitLabGroup(11L, ORIGIN)).thenReturn(Optional.of(42L));
        when(accounts.providerAccount(11L))
                .thenReturn(Optional.of(new WorkspaceProviderAccounts.ProviderAccount("group", null)));
        when(preflight.resolveAccountId("fresh", ORIGIN, "group")).thenReturn(42L);

        var reconnect = strategy.initiate(REQUEST);

        assertThat(reconnect.instanceKey()).isEqualTo(ORIGIN);
        assertThat(reconnect.credentials()).isEqualTo(new BearerToken("fresh", null));
    }

    @Test
    void shouldRefuseAGroupThatIsNotTheDisconnectedOne() {
        when(instance.require(null)).thenReturn(ORIGIN);
        when(sources.findDisconnectedGitLabGroup(11L, ORIGIN)).thenReturn(Optional.of(42L));
        when(accounts.providerAccount(11L))
                .thenReturn(Optional.of(new WorkspaceProviderAccounts.ProviderAccount("group", null)));
        when(preflight.resolveAccountId("fresh", ORIGIN, "group")).thenReturn(43L);

        assertThatThrownBy(() -> strategy.initiate(REQUEST)).isInstanceOf(InvalidInputException.class);
    }

    @Test
    void eraseLocalData_erasesTheScmMirrorWithoutCallingGitLab() {
        strategy.eraseLocalData(new IntegrationRef(IntegrationKind.GITLAB, 11L, "group-99", 7L));

        verify(contentEraser).eraseWorkspaceScmMirror(11L);
        verifyNoInteractions(webhookService);
    }
}
