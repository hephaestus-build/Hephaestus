package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The history of a connection is a record for people, so it takes an event that it already holds. */
@Tag("database")
class ConnectionHistoryIndexMigrationTest {
    private static final String CHANGELOG = "-refactor-connection-history-index.xml";
    private static final String INDEX = "uq_connection_audit_idempotency";

    @Test
    void shouldTakeARepeatedEventAndKeepEveryRowWhenTheUpgradeIsRolledBack() throws Exception {
        String name = "connection_history_index";
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status) VALUES
                  (977901,'history-a','A','history-a','ORG','ACTIVE');
                INSERT INTO connection(id,workspace_id,kind,instance_key,state,config) VALUES
                  (977911,977901,'GITHUB','a','ACTIVE','{"type":"GITHUB_PAT"}');
                """);
        event(owner, "'delivery'");
        event(owner, "NULL");
        assertThatThrownBy(() -> event(owner, "'delivery'")).hasStackTraceContaining(INDEX);

        upgrade(owner);
        event(owner, "'delivery'");
        event(owner, "NULL");

        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }
        assertThat(PracticeMigrationFixture.column(
                        owner, "SELECT count(*) FROM connection_audit WHERE connection_id = 977911"))
                .containsExactly("4");
        assertThatThrownBy(() -> event(owner, "'delivery'")).hasStackTraceContaining(INDEX);
        assertThatThrownBy(() -> event(owner, "NULL")).hasStackTraceContaining(INDEX);

        // A stopped process can commit a change set before Liquibase records it, so a second run must also pass.
        upgrade(owner);
        PracticeMigrationFixture.execute(
                owner, "DELETE FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG + "'");
        upgrade(owner);
        event(owner, "NULL");
    }

    private static void upgrade(TestDatabase owner) throws Exception {
        try (var liquibase = liquibase(owner)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }

    private static void event(TestDatabase owner, String correlationId) {
        PracticeMigrationFixture.execute(
                owner,
                "INSERT INTO connection_audit(connection_id,workspace_id,event_type,to_state,actor_kind,correlation_id)"
                        + " VALUES (977911,977901,'REPEATED','ACTIVE','SYSTEM'," + correlationId + ")");
    }

    private static Liquibase liquibase(TestDatabase owner) throws Exception {
        var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }
}
