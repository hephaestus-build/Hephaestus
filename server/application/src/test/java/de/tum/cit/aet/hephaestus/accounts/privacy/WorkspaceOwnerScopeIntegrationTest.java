package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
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
    private ActorPlaces places;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private static long account() {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc().queryForObject("""
                        INSERT INTO account(organization_id,display_name)
                        SELECT id,'Sam' FROM organization WHERE first_organization RETURNING id
                        """, Long.class));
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
    void shouldVisitEveryOrganizationOnlyForAnAccountOfTheFirst() throws Exception {
        databaseTestUtils.cleanDatabase();
        var owner = PostgreSQLTestContainer.ownerJdbc();
        long first = Objects.requireNonNull(
                owner.queryForObject("SELECT id FROM organization WHERE first_organization", Long.class));
        long second = Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO organization(host,name) VALUES ('visits.example.test','Course') RETURNING id",
                Long.class));
        var transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(status -> {
            long account = account();
            owners.ofPerson(account, List.of());
            String bound = "SELECT current_organization() || ':' || current_owner_account() || ':'"
                    + " || current_setting('hephaestus.owner_person')";
            var before = jdbc.queryForObject(bound, String.class);
            var visited = new ArrayList<Long>();
            places.inOrganizations(organization -> {
                visited.add(organization);
                assertThat(jdbc.queryForObject("SELECT current_organization()", Long.class))
                        .isEqualTo(organization);
                assertThat(jdbc.queryForObject("SELECT current_owner_account()", Long.class))
                        .isNull();
            });
            assertThat(visited).containsExactly(first, second);
            assertThat(jdbc.queryForObject(bound, String.class)).isEqualTo(before);
        });
        // Under the binding of the person this query finds no rows, and the erasure would take that for success.
        assertThatThrownBy(() -> transaction.executeWithoutResult(
                        status -> places.inOrganizations(organization -> jdbc.queryForObject(
                                "SELECT count(*) FROM emergency_access WHERE workspace_id > 0", Long.class))))
                .hasStackTraceContaining("no workspace is bound");
        new OrganizationContext(second, "visits.example.test", false)
                .fromFirstHost()
                .call(() -> transaction.execute(status -> {
                    var visited = new ArrayList<Long>();
                    places.inOrganizations(visited::add);
                    assertThat(visited).containsExactly(second);
                    return true;
                }));
    }

    @Test
    void shouldOpenNoWorkspaceForAVisitWithoutOneAndRestoreTheCaller() {
        var transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(11);
            places.inNoWorkspace(() -> {
                assertThat(jdbc.queryForObject("SELECT workspace_or_none()", Long.class))
                        .isNull();
                assertThatThrownBy(() -> owners.ofWorkspaceJob(11)).isInstanceOf(IllegalStateException.class);
            });
            assertThat(jdbc.queryForObject("SELECT current_setting('hephaestus.owner_workspace')", String.class))
                    .isEqualTo("11");
        });
        for (String function : List.of("required_workspace", "workspace_or_person", "workspace_or_account"))
            assertThatThrownBy(() -> transaction.executeWithoutResult(
                            status -> places.inNoWorkspace(() -> jdbc.queryForList("SELECT " + function + "()"))))
                    .hasStackTraceContaining("no workspace is bound");
        assertThatThrownBy(() ->
                        transaction.executeWithoutResult(status -> jdbc.queryForList("SELECT workspace_or_none()")))
                .hasStackTraceContaining("no workspace is bound");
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
            var scope = new AccountOwnerScope(jdbc);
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
