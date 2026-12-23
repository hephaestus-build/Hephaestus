package de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.SharedTokens;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

@Tag("unit")
class GitLabTokenRotationSchedulerTest extends BaseUnitTest {
    private static final long FIRST = 1L;
    private static final long SECOND = 2L;

    @Mock
    private ConnectionQueries connections;

    @Mock
    private ActiveWorkspaceIds activeWorkspaces;

    @Mock
    private GitLabWebhookService webhooks;

    @Mock
    private SharedTokens sharedTokens;

    private GitLabTokenRotationScheduler scheduler;

    @BeforeEach
    void connectBothWorkspaces() {
        scheduler = new GitLabTokenRotationScheduler(connections, activeWorkspaces, webhooks, sharedTokens);
        when(connections.findWorkspaceIdsByKindAndState(IntegrationKind.GITLAB, ConnectionState.ACTIVE))
                .thenReturn(List.of(FIRST, SECOND));
        when(activeWorkspaces.isActiveTeam(SECOND)).thenReturn(true);
    }

    @Test
    void shouldCheckOnlyTheTokensOfActiveTeams() {
        when(activeWorkspaces.isActiveTeam(FIRST)).thenReturn(false);

        scheduler.rotateTokens();

        verify(webhooks, never()).rotateTokenIfNeeded(FIRST);
        verify(webhooks).rotateTokenIfNeeded(SECOND);
    }

    @Test
    void shouldCheckTheNextWorkspaceWhenOneCheckFails() {
        when(activeWorkspaces.isActiveTeam(FIRST)).thenReturn(true);
        doThrow(new IllegalStateException("provider unavailable"))
                .when(webhooks)
                .rotateTokenIfNeeded(FIRST);

        scheduler.rotateTokens();

        verify(webhooks).rotateTokenIfNeeded(SECOND);
    }

    @Test
    void shouldCompareTheTokensBeforeItChecksOne() {
        when(activeWorkspaces.isActiveTeam(FIRST)).thenReturn(true);

        scheduler.rotateTokens();

        var order = inOrder(sharedTokens, webhooks);
        order.verify(sharedTokens).compare(IntegrationKind.GITLAB);
        order.verify(webhooks).rotateTokenIfNeeded(FIRST);
        order.verify(webhooks).rotateTokenIfNeeded(SECOND);
    }

    @Test
    void shouldCheckTheTokensWhenTheComparisonFails() {
        when(activeWorkspaces.isActiveTeam(FIRST)).thenReturn(true);
        when(sharedTokens.compare(IntegrationKind.GITLAB)).thenThrow(new IllegalStateException("database unavailable"));

        scheduler.rotateTokens();

        verify(webhooks).rotateTokenIfNeeded(SECOND);
    }
}
