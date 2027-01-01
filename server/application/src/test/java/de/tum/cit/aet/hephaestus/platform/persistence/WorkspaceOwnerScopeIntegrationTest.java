package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.organizations.workspaces.PersonalSpaceFixtures;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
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

    @Autowired
    private JdbcTemplate jdbc;

    private long account() {
        return fixtureSql.read(
                rows -> Objects.requireNonNull(rows.queryForObject("SELECT min(id) FROM account", Long.class)));
    }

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
            long account = account();
            owners.ofJob(account);
            assertThatThrownBy(() -> owners.ofJob(account + 1)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> owners.ofWorkspaceJob(12)).isInstanceOf(IllegalStateException.class);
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
            assertThatThrownBy(() -> owners.inWorkspaceJob(12, () -> {})).isInstanceOf(IllegalStateException.class);
            owners.ofWorkspaceJob(11);
        });
        transaction.executeWithoutResult(status -> {
            long account = account();
            owners.ofJob(account);
            owners.inWorkspaceJob(11, () -> owners.ofJob(account));
            assertThat(jdbc.queryForObject("SELECT current_owner_account()", Long.class))
                    .isEqualTo(account);
        });
        transaction.executeWithoutResult(status -> {
            owners.ofBoardJob(11, 15);
            assertThatThrownBy(() -> owners.inWorkspaceJob(12, () -> {})).isInstanceOf(IllegalStateException.class);
        });
    }

    @Test
    void shouldAllowAWorkspaceAfterAnAccountButNotAfterABoard() {
        var transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(status -> {
            long account = account();
            owners.ofJob(account);
            owners.ofWorkspaceJob(11);
            assertThat(jdbc.queryForObject("SELECT current_owner_account()", Long.class))
                    .isEqualTo(account);
            assertThatThrownBy(() -> owners.ofJob(account + 1)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> owners.ofWorkspaceJob(12)).isInstanceOf(IllegalStateException.class);
        });
        transaction.executeWithoutResult(status -> {
            owners.ofBoardJob(11, 15);
            assertThatThrownBy(() -> owners.ofWorkspaceJob(11)).isInstanceOf(IllegalStateException.class);
        });
    }

    @Test
    void shouldNeverHoldAPersonsSlackUsersTogetherWithAWorkspace() {
        long account = account();
        long slack = fixtureSql.read(rows -> Objects.requireNonNull(rows.queryForObject("""
                INSERT INTO integration_server (type, server_url, created_at)
                VALUES ('SLACK', 'https://slack.com', now())
                ON CONFLICT ON CONSTRAINT uq_integration_server DO UPDATE SET server_url = excluded.server_url
                RETURNING id
                """, Long.class)));
        var people = List.of(new PersonIdentity(slack, "U1", "T1"));
        String bound = "SELECT slack_team_id || '/' || slack_user_id FROM public.current_owner_slack_users()";
        var transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(status -> {
            owners.ofPerson(null, people);
            assertThat(jdbc.queryForList(bound, String.class)).containsExactly("T1/U1");
            assertThatThrownBy(() -> owners.ofWorkspaceJob(11)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> owners.ofBoardJob(11, 15)).isInstanceOf(IllegalStateException.class);
            // The next people replace them, and none ends the binding.
            owners.ofPerson(account, List.of(new PersonIdentity(slack, "U2", "T1")));
            assertThat(jdbc.queryForList(bound, String.class)).containsExactly("T1/U2");
            owners.ofPerson(account, List.of());
            assertThat(jdbc.queryForList(bound, String.class)).isEmpty();
        });
        transaction.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(11);
            assertThatThrownBy(() -> owners.ofPerson(null, people)).isInstanceOf(IllegalStateException.class);
        });
        // A pooled connection keeps an empty setting, and that is no person.
        transaction.executeWithoutResult(status -> owners.ofWorkspaceJob(11));
    }

    @Test
    void shouldEnterOnlyThePersonalSpaceOfTheErasedPersonAndReturnToThePerson() {
        String insert = "INSERT INTO account (display_name) VALUES ('Owner of a space') RETURNING id";
        long account = fixtureSql.read(rows -> Objects.requireNonNull(rows.queryForObject(insert, Long.class)));
        long other = fixtureSql.read(rows -> Objects.requireNonNull(rows.queryForObject(insert, Long.class)));
        long own = fixtureSql.read(rows -> PersonalSpaceFixtures.insert(rows, account));
        long foreign = fixtureSql.read(rows -> PersonalSpaceFixtures.insert(rows, other));
        String person = "SELECT current_setting('hephaestus.owner_person')";
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofPerson(account, List.of());
            String bound = jdbc.queryForObject(person, String.class);
            owners.inErasedPersonalSpace(own, () -> {
                owners.ofWorkspaceJob(own);
                assertThat(jdbc.queryForObject("SELECT required_workspace()", Long.class))
                        .isEqualTo(own);
            });
            assertThat(jdbc.queryForObject(person, String.class)).isEqualTo(bound);
            assertThatThrownBy(() -> owners.ofWorkspaceJob(own)).isInstanceOf(IllegalStateException.class);
            for (long refused : new long[] {foreign, 11})
                assertThatThrownBy(() -> owners.inErasedPersonalSpace(refused, () -> {}))
                        .isInstanceOf(IllegalStateException.class);
        });
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofPerson(null, List.of(new PersonIdentity(1, "identity-without-an-account", null)));
            assertThatThrownBy(() -> owners.inErasedPersonalSpace(own, () -> {}))
                    .isInstanceOf(IllegalStateException.class);
        });
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            owners.ofBoardJob(own, 15);
            assertThatThrownBy(() -> owners.inErasedPersonalSpace(own, () -> {}))
                    .isInstanceOf(IllegalStateException.class);
        });
    }

    @Test
    void shouldLimitReadsAndWritesAndForgetTheOwnerOnConnectionReuse() throws SQLException {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var app = PostgreSQLTestContainer.application();
        long organization = fixtureSql.first().id();
        owner.update("""
                INSERT INTO workspace(id,organization_id,display_name,slug,status,created_at)
                VALUES (11,?,'First','first','ACTIVE',now()),(12,?,'Second','second','ACTIVE',now())
                """, organization, organization);
        owner.execute("CREATE SCHEMA workspace_policy_fixture");
        try (var connection = DriverManager.getConnection(app.jdbcUrl(), app.username(), app.password())) {
            owner.execute("""
                    CREATE TABLE workspace_policy_fixture.notes (workspace_id bigint NOT NULL, detail text);
                    INSERT INTO workspace_policy_fixture.notes VALUES (11, 'first'), (12, 'second');
                    ALTER TABLE workspace_policy_fixture.notes ENABLE ROW LEVEL SECURITY;
                    CREATE POLICY workspace_owner ON workspace_policy_fixture.notes TO hephaestus_app
                        USING (workspace_id = public.required_workspace())
                        WITH CHECK (workspace_id = public.required_workspace());
                    GRANT USAGE ON SCHEMA workspace_policy_fixture TO hephaestus_app;
                    GRANT SELECT, INSERT, UPDATE ON workspace_policy_fixture.notes TO hephaestus_app
                    """);
            var dataSource = new SingleConnectionDataSource(connection, true);
            var jdbc = new JdbcTemplate(dataSource);
            jdbc.queryForObject(
                    "SELECT set_config('hephaestus.organization_id', ?::text, false)", String.class, organization);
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
            assertThatThrownBy(() -> jdbc.queryForList(read, String.class))
                    .hasStackTraceContaining("no workspace is bound");
            assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                        scope.ofWorkspaceJob(12);
                        jdbc.update("INSERT INTO workspace_policy_fixture.notes VALUES (11, 'foreign')");
                    }))
                    .isInstanceOf(DataAccessException.class)
                    .rootCause()
                    .hasMessageContaining("row-level security");
            assertThatThrownBy(() -> jdbc.queryForList(read, String.class))
                    .hasStackTraceContaining("no workspace is bound");
            transaction.executeWithoutResult(status -> {
                scope.ofWorkspaceJob(12);
                assertThat(jdbc.queryForList(read, String.class)).containsExactly("second");
            });
        } finally {
            owner.execute("DROP SCHEMA workspace_policy_fixture CASCADE");
        }
    }
}
