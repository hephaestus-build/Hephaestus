package de.tum.cit.aet.hephaestus.work.scm.github.installation.adoption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService.AppInstallation;
import de.tum.cit.aet.hephaestus.work.scm.github.lifecycle.GitHubInstallationProvisioning;
import de.tum.cit.aet.hephaestus.work.scm.github.workspace.GitHubWorkspaceDataSyncTrigger;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.transaction.support.TransactionTemplate;

/** A person connects a workspace to an installation, and GitHub's webhook on it came before or is still to come. */
class GitHubInstallationReconnectionIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private GitHubInstallationRequests requests;

    @Autowired
    private GitHubInstallationProvisioning provisioning;

    @Autowired
    private OrganizationService organizations;

    @Autowired
    private ConnectionService connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    private final GitHubAppTokenService appTokens = mock(GitHubAppTokenService.class);
    private final GitHubWorkspaceDataSyncTrigger dataSync = mock(GitHubWorkspaceDataSyncTrigger.class);
    private final List<Runnable> scheduled = new ArrayList<>();
    private final AsyncTaskExecutor executor = new TaskExecutorAdapter(scheduled::add);
    private final long installation = newId();
    private final long organization = newId();
    private final String login = "reconnection-" + organization;

    private GitHubInstallationReconnection reconnection;

    @BeforeEach
    void setUp() {
        reconnection = new GitHubInstallationReconnection(
                requests, new GitHubInstallationReader(appTokens), provisioning, dataSync, executor);
        when(appTokens.installation(anyLong()))
                .thenReturn(new AppInstallation(
                        installation,
                        "Organization",
                        new AppInstallation.Account(organization, login, null),
                        "all",
                        null));
    }

    @Test
    void shouldLinkTheOrganizationAndSyncWhenTheWebhookCameFirst() {
        var workspace = workspace();
        transactions.executeWithoutResult(status ->
                requests.recordPending(installation, organization, login, GitHubInstallationAccountKind.ORGANIZATION));

        connect(workspace);
        assertThat(scheduled).as("nothing calls GitHub in the transaction").hasSize(1);
        scheduled.getFirst().run();

        assertThat(workspaces.findById(workspace.getId()))
                .map(Workspace::getOrganizationId)
                .contains(organizations
                        .findId(
                                organization,
                                Objects.requireNonNull(ensureGitHubProvider().getId()))
                        .orElseThrow());
        verify(dataSync).syncOnStartup(eq(workspace.getId()), eq(true));
    }

    @Test
    void shouldLeaveTheRestToTheWebhookThatIsStillToCome() {
        connect(workspace());

        assertThat(scheduled).isEmpty();
        verifyNoInteractions(dataSync);
    }

    private Workspace workspace() {
        return createWorkspace(login, login, login, AccountType.ORG, persistUser("owner-" + organization));
    }

    private void connect(Workspace workspace) {
        transactions.executeWithoutResult(status -> {
            reconnection.hold(installation);
            connections.upsertGitHubAppConnection(workspace, 1L, installation, login, "connect-" + installation);
            reconnection.connected(installation, workspace.getId());
        });
    }

    private static long newId() {
        return ThreadLocalRandom.current().nextLong(1_000_000, Integer.MAX_VALUE);
    }
}
