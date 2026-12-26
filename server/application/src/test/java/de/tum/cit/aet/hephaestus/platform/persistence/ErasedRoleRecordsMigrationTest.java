package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** An activity record of the previous release can lose its person after the upgrade; a rollback brings the old guard back. */
@Tag("database")
class ErasedRoleRecordsMigrationTest {
    private static final String CHANGELOG = "-fix-erased-role-records.xml";

    @Test
    void shouldPermitTheErasureOfAnActivityRecordUntilTheRollback() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "erased_role_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                VALUES(995952,'w995952','W995952','w995952','ORG','ACTIVE');
                INSERT INTO config_audit_event(id,workspace_id,actor_kind,entity_type,entity_id,action,changed_keys)
                VALUES(995953,995952,'SYSTEM','ACTIVITY_AUTOMATION','4711','UPDATED',ARRAY['treatAsAutomation']),
                      (995954,995952,'SYSTEM','ACTIVITY_AUTOMATION','4712','UPDATED',ARRAY['treatAsAutomation']),
                      (995955,995952,'SYSTEM','WORKSPACE_ROLE','4713','UPDATED',ARRAY['role']);
                """);

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            PracticeMigrationFixture.execute(database, erase(995953));

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);

            assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, erase(995954)))
                    .rootCause()
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("config_audit_event is append-only");
            PracticeMigrationFixture.execute(database, erase(995955));
        }

        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT entity_id FROM config_audit_event WHERE workspace_id = 995952 ORDER BY id"))
                .containsExactly("ERASED", "4712", "ERASED");
    }

    private static String erase(long record) {
        return "UPDATE config_audit_event SET entity_id = 'ERASED' WHERE id = " + record;
    }
}
