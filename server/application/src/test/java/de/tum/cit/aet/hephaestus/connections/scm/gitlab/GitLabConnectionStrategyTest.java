package de.tum.cit.aet.hephaestus.connections.scm.gitlab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.InitiateRequest;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.connect.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

// A GitLab PAT has no provider uninstall event; disconnect must erase the mirrored content.
class GitLabConnectionStrategyTest extends BaseUnitTest {
    private static final String ORIGIN = "https://gitlab.example.test";
    private static final InitiateRequest REQUEST = new InitiateRequest(11L, IntegrationKind.GITLAB, null, "fresh", 3L);

    @Mock
    private GitLabConnectionRepository connections;

    @Mock
    private WorkspaceProviderAccounts accounts;

    @Mock
    private GitLabWorkspaceInstance instance;

    @Mock
    private GitLabPreflightService preflight;

    @InjectMocks
    private GitLabConnectionStrategy strategy;

    @Test
    void shouldReconnectTheDisconnectedGroupWithTheNewToken() {
        when(instance.require(null)).thenReturn(ORIGIN);
        when(connections.findDisconnectedConfigs(11L, ORIGIN))
                .thenReturn(List.of(new GitLabConfig(ORIGIN, 42L, null, Set.of(), null)));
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
        when(connections.findDisconnectedConfigs(11L, ORIGIN))
                .thenReturn(List.of(new GitLabConfig(ORIGIN, 42L, null, Set.of(), null)));
        when(accounts.providerAccount(11L))
                .thenReturn(Optional.of(new WorkspaceProviderAccounts.ProviderAccount("group", null)));
        when(preflight.resolveAccountId("fresh", ORIGIN, "group")).thenReturn(43L);

        assertThatThrownBy(() -> strategy.initiate(REQUEST)).isInstanceOf(InvalidInputException.class);
    }
}
