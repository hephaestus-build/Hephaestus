package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.AppInstallations;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubApp;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobAspect;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** The daily comparison closes a workspace through the same path as the uninstall event. GitHub is a fixture. */
class GitHubMissedUninstallsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private WorkspaceRepository workspaces;

    @MockitoSpyBean
    private GitHubAppTokenService tokens;

    @Autowired
    private ConnectionRepository rows;

    @Autowired
    private StoredConnectionQuery connections;

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    private OrganizationJobAspect organizationJobs;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @UnboundEntryPoint
    @Test
    void shouldCloseOnlyTheWorkspacesWhoseUninstallEventNeverArrived() {
        // An app of its own, so the comparison does not reach the workspaces of other tests.
        long appId = newId();
        Mockito.doReturn(appId).when(tokens).appId();
        long uninstalled = newId();
        long installed = newId();
        Workspace lost = connectedWorkspace(appId, uninstalled);
        Workspace alsoLost = connectedWorkspace(appId, uninstalled);
        Workspace kept = connectedWorkspace(appId, installed);
        long suspended = newId();
        Workspace paused = connectedWorkspace(appId, suspended);
        fixtureSql
                .first()
                .bind()
                .run(() -> binding.reportSuspension(
                        paused.getId(),
                        connections
                                .active(paused.getId(), IntegrationKind.GITHUB)
                                .getFirst()
                                .id(),
                        suspended,
                        true));
        long unknownApp = newId();
        Workspace unknown = connectedWorkspace(appId, unknownApp);
        jdbc.update("UPDATE connection SET github_app_id = NULL WHERE workspace_id = ?", unknown.getId());
        // GitHub lists one installation, and answers “not found” for the others.
        var app = mock(GitHubApp.class);
        when(app.isAppConfigured()).thenReturn(true);
        when(app.appId()).thenReturn(appId);
        var github = mock(AppInstallations.class);
        when(github.ids()).thenReturn(List.of(installed));
        var schedule = new AspectJProxyFactory(
                new GitHubMissedUninstalls(app, github, connections, binding, new SimpleMeterRegistry()));
        schedule.setProxyTargetClass(true);
        schedule.addAspect(organizationJobs);
        GitHubMissedUninstalls uninstalls = schedule.getProxy();

        // One run closes one of so few.
        uninstalls.closeMissed();
        uninstalls.closeMissed();

        assertThat(closed(lost)).isTrue();
        assertThat(closed(alsoLost)).isTrue();
        assertThat(closed(paused))
                .as("a suspended installation is compared too")
                .isTrue();
        assertThat(closed(kept)).isFalse();
        assertThat(closed(unknown)).as("its app is not known").isFalse();
    }

    private Workspace connectedWorkspace(long appId, long installationId) {
        return fixtureSql.first().bind().call(() -> {
            Workspace workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("missed-" + newId()));
            var source = new Connection(
                    workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installationId, appId, null));
            ConnectionFixtures.reachState(source, ConnectionState.ACTIVE);
            rows.saveAndFlush(source);
            return workspace;
        });
    }

    private boolean closed(Workspace workspace) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT w.status = 'SUSPENDED' AND w.closing_at IS NOT NULL AND c.state = 'DISCONNECTED'
                FROM workspace w JOIN connection c ON c.workspace_id = w.id
                WHERE w.id = ?
                """, Boolean.class, workspace.getId()));
    }

    private static long newId() {
        return Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L) + 1;
    }
}
