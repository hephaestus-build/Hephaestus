package de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycleEvent.Activated;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRegistrationResult;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts.ProviderAccount;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts.SourceAccount;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

@Tag("unit")
class GitLabWebhookSchedulerTest extends BaseUnitTest {

    private static final SourceAccount FIRST = new SourceAccount(1L, "first-group");
    private static final SourceAccount SECOND = new SourceAccount(2L, "second-group");

    @Mock
    private GitLabWebhookService webhooks;

    @Mock
    private WorkspaceProviderAccounts accounts;

    private GitLabWebhookScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new GitLabWebhookScheduler(webhooks, accounts);
        lenient().when(webhooks.isRegistrationEnabled()).thenReturn(true);
        lenient().when(webhooks.registerWebhook(any())).thenReturn(GitLabWebhookRegistrationResult.success(99L, 42L));
        lenient().when(accounts.activeSourceAccounts()).thenReturn(List.of(FIRST, SECOND));
        lenient().when(accounts.providerAccount(1L)).thenReturn(Optional.of(new ProviderAccount("first-group", null)));
    }

    @Test
    void shouldRegisterTheWebhookWhenAGitLabConnectionStarts() {
        scheduler.onActivated(new Activated(11L, 1L, IntegrationKind.GITLAB));

        verify(webhooks).registerWebhook(FIRST);
    }

    @Test
    void shouldRegisterOnceMoreWhenTheConnectionChangedDuringTheRegistration() {
        when(webhooks.registerWebhook(FIRST))
                .thenReturn(GitLabWebhookRegistrationResult.skipped(GitLabWebhookRegistrationResult.Reason.SUPERSEDED));

        scheduler.onActivated(new Activated(11L, 1L, IntegrationKind.GITLAB));

        verify(webhooks, times(2)).registerWebhook(FIRST);
    }

    @Test
    void shouldLeaveAConnectionToAnotherToolAlone() {
        scheduler.onActivated(new Activated(11L, 1L, IntegrationKind.OUTLINE));

        verify(webhooks, never()).registerWebhook(any());
    }

    @Test
    void shouldAskGitLabNothingWhileThisServerRegistersNoWebhooks() {
        when(webhooks.isRegistrationEnabled()).thenReturn(false);

        scheduler.onActivated(new Activated(11L, 1L, IntegrationKind.GITLAB));
        scheduler.registerMissing();

        verify(webhooks, never()).hasMissingHooks(anyLong());
        verify(webhooks, never()).registerWebhook(any());
    }

    @Test
    void shouldAskGitLabOnlyAboutAWorkspaceWithMissingHooks() {
        when(webhooks.hasMissingHooks(2L)).thenReturn(true);

        scheduler.registerMissing();

        verify(webhooks, never()).registerWebhook(FIRST);
        verify(webhooks).registerWebhook(SECOND);
    }

    @Test
    void shouldGoOnWithTheNextWorkspaceWhenARegistrationFails() {
        when(webhooks.hasMissingHooks(anyLong())).thenReturn(true);
        when(webhooks.registerWebhook(FIRST)).thenThrow(new IllegalStateException("Timeout on blocking read"));

        scheduler.registerMissing();

        verify(webhooks).registerWebhook(SECOND);
    }

    @Test
    void shouldGoOnWithTheNextWorkspaceWhenOneCannotBeCompared() {
        when(webhooks.hasMissingHooks(1L)).thenThrow(new IllegalStateException("unreadable configuration"));
        when(webhooks.hasMissingHooks(2L)).thenReturn(true);

        scheduler.registerMissing();

        verify(webhooks).registerWebhook(SECOND);
    }
}
