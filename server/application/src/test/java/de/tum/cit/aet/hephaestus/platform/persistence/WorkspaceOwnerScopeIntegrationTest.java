package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class WorkspaceOwnerScopeIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactions;

    @Test
    void shouldRequireATransaction() {
        assertThatThrownBy(() -> owners.ofWorkspaceJob(11)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldAllowOnlyTheSameWorkspaceInOneTransaction() {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofWorkspaceJob(11);
            owners.ofWorkspaceJob(11);
            assertThatThrownBy(() -> owners.ofWorkspaceJob(12)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> owners.ofJob(13)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> owners.ofBoardJob(11, 15)).isInstanceOf(IllegalStateException.class);
        });
    }

    @Test
    void shouldRunAStepInAnotherWorkspaceAndReturnToTheFirst() {
        var transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(status -> {
            for (long workspace : new long[] {12, 13})
                owners.inWorkspaceJob(workspace, () -> {
                    owners.ofWorkspaceJob(workspace);
                    assertThatThrownBy(() -> owners.ofWorkspaceJob(11)).isInstanceOf(IllegalStateException.class);
                });
            owners.ofWorkspaceJob(11);
            owners.inWorkspaceJob(12, () -> owners.ofWorkspaceJob(12));
            owners.ofWorkspaceJob(11);
        });
        transaction.executeWithoutResult(status -> {
            owners.ofJob(13);
            assertThatThrownBy(() -> owners.inWorkspaceJob(11, () -> {})).isInstanceOf(IllegalStateException.class);
        });
        transaction.executeWithoutResult(status -> {
            owners.ofBoardJob(11, 15);
            assertThatThrownBy(() -> owners.inWorkspaceJob(12, () -> {})).isInstanceOf(IllegalStateException.class);
        });
    }

    @Test
    void shouldRefuseAWorkspaceAfterAnAccountOrBoard() {
        var transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(status -> {
            owners.ofJob(13);
            assertThatThrownBy(() -> owners.ofWorkspaceJob(11)).isInstanceOf(IllegalStateException.class);
        });
        transaction.executeWithoutResult(status -> {
            owners.ofBoardJob(11, 15);
            assertThatThrownBy(() -> owners.ofWorkspaceJob(11)).isInstanceOf(IllegalStateException.class);
        });
    }

    @Test
    void shouldLimitReadsAndWritesAndForgetTheOwnerOnConnectionReuse() throws SQLException {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var app = PostgreSQLTestContainer.application();
        owner.execute("CREATE SCHEMA workspace_policy_fixture");
        try (var connection = DriverManager.getConnection(app.jdbcUrl(), app.username(), app.password())) {
            owner.execute("""
                    CREATE TABLE workspace_policy_fixture.notes (workspace_id bigint NOT NULL, detail text);
                    INSERT INTO workspace_policy_fixture.notes VALUES (11, 'first'), (12, 'second');
                    ALTER TABLE workspace_policy_fixture.notes ENABLE ROW LEVEL SECURITY;
                    CREATE POLICY workspace_owner ON workspace_policy_fixture.notes TO hephaestus_app
                        USING (workspace_id = public.current_owner_workspace())
                        WITH CHECK (workspace_id = public.current_owner_workspace());
                    GRANT USAGE ON SCHEMA workspace_policy_fixture TO hephaestus_app;
                    GRANT SELECT, INSERT, UPDATE ON workspace_policy_fixture.notes TO hephaestus_app
                    """);
            var dataSource = new SingleConnectionDataSource(connection, true);
            var jdbc = new JdbcTemplate(dataSource);
            var scope = new OwnerScope(jdbc);
            var transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
            String read = "SELECT detail FROM workspace_policy_fixture.notes";
            transaction.executeWithoutResult(status -> {
                scope.ofWorkspaceJob(11);
                assertThat(jdbc.queryForList(read, String.class)).containsExactly("first");
                assertThat(jdbc.update(
                                "UPDATE workspace_policy_fixture.notes SET detail = 'changed' WHERE workspace_id = 12"))
                        .isZero();
            });
            assertThat(jdbc.queryForList(read, String.class)).isEmpty();
            assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                        scope.ofWorkspaceJob(12);
                        jdbc.update("INSERT INTO workspace_policy_fixture.notes VALUES (11, 'foreign')");
                    }))
                    .isInstanceOf(DataAccessException.class)
                    .rootCause()
                    .hasMessageContaining("row-level security");
            assertThat(jdbc.queryForList(read, String.class)).isEmpty();
            transaction.executeWithoutResult(status -> {
                scope.ofWorkspaceJob(12);
                assertThat(jdbc.queryForList(read, String.class)).containsExactly("second");
            });
        } finally {
            owner.execute("DROP SCHEMA workspace_policy_fixture CASCADE");
        }
    }
}
