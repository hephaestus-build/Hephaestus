package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation.GitHubAccountType;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation.GitHubInstallationBinding;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SharedTestDoubles.LateFailingWorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** A pause ends Slack authorization even for a connection that ended earlier (ADR 0134). */
class WorkspaceTransitionsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private WorkspaceLifecycleService lifecycle;

    /** An erasure of a person binds no workspace before it calls. */
    @Autowired
    private WorkspaceLifecycleService erasure;

    @Autowired
    private ConnectionRepository connections;

    private GitHubInstallationBinding installations;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void callers(FixtureSql fixtures, WorkspaceLifecycleService lifecycle, GitHubInstallationBinding installations) {
        this.lifecycle = fixtures.asWorkspaceCaller(lifecycle);
        this.installations = fixtures.asWorkspaceCaller(installations);
    }

    @Autowired
    private LateFailingWorkspacePurgeContributor stopPurge;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Test
    void shouldEndAuthorizationOnceWhenAnAdminPausesTwiceAndResumes() {
        var workspace = team("paused");
        long paused = slack(workspace.getId(), ConnectionState.ACTIVE);
        long other = slack(team("other").getId(), ConnectionState.ACTIVE);
        long before = generation(paused);
        long untouched = generation(other);

        lifecycle.suspendWorkspace("paused");
        assertThat(generation(paused)).isEqualTo(before + 1);
        lifecycle.suspendWorkspace("paused");
        assertThat(generation(paused)).isEqualTo(before + 1);
        lifecycle.resumeWorkspace("paused");
        assertThat(generation(paused)).isEqualTo(before + 1);
        assertThat(generation(other)).isEqualTo(untouched);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEndAuthorizationOnlyForAnActiveWorkspaceWhenTheOwnerRequestsDeletion(boolean alreadyPaused) {
        var workspace = team("to-delete");
        long owner = ownerOf(workspace);
        var context = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        // An ended connection needs no disconnect. Stop the purge so the request alone can change the generation.
        long id = slack(workspace.getId(), ConnectionState.DISCONNECTED);
        if (alreadyPaused) lifecycle.suspendWorkspace("to-delete");
        long before = generation(id);

        stopPurge.setFail(true);
        try {
            assertThat(lifecycle.purgeWorkspace(context, owner)).isFalse();
            assertThat(lifecycle.getWorkspaceStatus("to-delete")).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
            assertThat(generation(id)).isEqualTo(alreadyPaused ? before : before + 1);
            assertThat(lifecycle.purgeWorkspace(context, owner)).isFalse();
            assertThat(generation(id)).isEqualTo(alreadyPaused ? before : before + 1);
        } finally {
            stopPurge.setFail(false);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEndAuthorizationOnlyForAnActiveWorkspaceWhenRecoveryPurgesIt(boolean alreadyPaused) {
        var workspace = team("to-purge");
        long id = slack(workspace.getId(), ConnectionState.DISCONNECTED);
        // The purge also deletes the Slack app of the workspace, which ends the authorization on its own.
        fixtureRows.update("UPDATE connection SET app_id = NULL WHERE id = ?", id);
        if (alreadyPaused) lifecycle.suspendWorkspace("to-purge");
        long before = generation(id);

        assertThat(OrganizationJobs.workspace(workspace.getId()).call(() -> lifecycle.purgeAgain(workspace.getId())))
                .isTrue();
        assertThat(generation(id)).isEqualTo(alreadyPaused ? before : before + 1);
    }

    @Test
    void shouldEndAuthorizationOnceWhenGitHubReportsAnUninstallTwice() {
        ensureGitHubProvider();
        var workspace = workspaceWithInstallation(801L, 802L, "installed", GitHubAccountType.ORGANIZATION, null);
        long id = slack(workspace.getId(), ConnectionState.ACTIVE);
        long before = generation(id);

        long source = WorkspaceTestFixtures.sourceId(workspace.getId());
        installations.end(workspace.getId(), source, 801L);
        assertThat(generation(id)).isEqualTo(before + 1);
        installations.end(workspace.getId(), source, 801L);
        assertThat(generation(id)).isEqualTo(before + 1);
    }

    @Test
    void shouldEndAuthorizationOnceWhenErasureSuspendsAPersonalSpace() {
        long space = personalSpace();
        long id = slack(space, ConnectionState.ACTIVE);
        long before = generation(id);

        erasure.suspendPersonalSpaceForErasure(space);
        assertThat(generation(id)).isEqualTo(before + 1);
        erasure.suspendPersonalSpaceForErasure(space);
        assertThat(generation(id)).isEqualTo(before + 1);
    }

    @Test
    void shouldRollBackBothChangesWhenTheTransactionRollsBack() {
        var workspace = team("rollback");
        long id = slack(workspace.getId(), ConnectionState.ACTIVE);
        long before = generation(id);
        fixtureSql.transactionsOf(workspace.getId()).executeWithoutResult(status -> {
            lifecycle.suspendWorkspace("rollback");
            assertThat(generation(id)).isEqualTo(before + 1);
            assertThat(fixtureRows.queryForObject(
                            "SELECT status FROM workspace WHERE id = ?", String.class, workspace.getId()))
                    .isEqualTo("SUSPENDED");
            status.setRollbackOnly();
        });

        assertThat(lifecycle.getWorkspaceStatus("rollback")).isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(generation(id)).isEqualTo(before);
    }

    @Test
    void shouldKeepTheSpaceActiveWhenAuthorizationCannotEndDuringRecovery() {
        long owner = Objects.requireNonNull(persistAccount("Recovery").getId());
        long space = PersonalSpaceFixtures.insert(jdbc, owner);
        long id = slack(space, ConnectionState.DISCONNECTED);
        fixtureRows.update("UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = ?", owner);
        // Force the increment to fail before the purge can delete the space.
        fixtureRows.update("UPDATE connection SET authorization_generation = ? WHERE id = ?", Long.MAX_VALUE, id);

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> erasure.erasePersonalSpace(owner)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasRootCauseMessage("ERROR: bigint out of range");
        assertThat(fixtureRows.queryForObject("SELECT status FROM workspace WHERE id = ?", String.class, space))
                .isEqualTo("ACTIVE");
        assertThat(generation(id)).isEqualTo(Long.MAX_VALUE);
    }

    private Workspace team(String slug) {
        return createWorkspace(slug, slug, slug, AccountType.ORG, persistUser(slug + "-owner"));
    }

    private long personalSpace() {
        return PersonalSpaceFixtures.insert(
                jdbc, Objects.requireNonNull(persistAccount("Personal").getId()));
    }

    private long slack(long workspaceId, ConnectionState state) {
        var connection = ConnectionFixtures.slack(workspaceId, new SlackConfig("T" + workspaceId, null, null));
        ConnectionFixtures.reachState(connection, state);
        return Objects.requireNonNull(connections.saveAndFlush(connection).getId());
    }

    private long generation(long id) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT authorization_generation FROM connection WHERE id = ?", Long.class, id));
    }
}
