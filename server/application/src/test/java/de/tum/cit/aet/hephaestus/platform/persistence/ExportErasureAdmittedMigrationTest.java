package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * #5622: an erasure admitted before this release froze feedback that a ready export still holds, and nothing expires
 * that export until the erasure's feedback step runs. The upgrade expires it once, keeps the export of an account that
 * no active erasure names, and installs the admission triggers. The data correction stops a rollback.
 */
@Tag("database")
class ExportErasureAdmittedMigrationTest {
    private static final String CHANGELOG = "-fix-export-withholds-frozen-feedback.xml";
    private static final String EXPORTS =
            "SELECT account_id || ':' || status FROM account_export WHERE account_id IN (978003,978007) ORDER BY account_id";

    @Test
    void shouldExpireTheReadyExportThatAnActiveErasureFroze() throws Exception {
        String name = "export_erasure_admitted_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        NativePracticeFixture.seedFeedbackParent(owner);
        readyExport(owner, 978003);
        readyExport(owner, 978007);
        // A stopped erasure froze the feedback that developer 978003 received.
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO person_data_request(id,completed_json,counts_json,created_at,expires_at,state,version,
                    scope_json,selections_json)
                VALUES('00000000-0000-0000-0000-000000978090','{}','{}',now(),now() + interval '1 day','FAILED',0,
                    '{"identities":[]}',
                    '{"feedback":{"rows":[{"columns":{"id":"00000000-0000-0000-0000-000000978041","workspace_id":"978001"}}]}}');
                """);

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(owner, EXPORTS))
                    .as("only the export that holds the frozen feedback expires")
                    .containsExactly("978003:EXPIRED", "978007:READY");
            assertThat(PracticeMigrationFixture.column(
                            owner,
                            "SELECT tgname FROM pg_trigger WHERE tgrelid = 'public.person_data_request'::regclass"
                                    + " AND tgname LIKE 'trg_person_data_request_%_exports' ORDER BY 1"))
                    .containsExactly(
                            "trg_person_data_request_admitted_exports", "trg_person_data_request_inserted_exports");

            assertThatThrownBy(() -> liquibase.rollback(1, new Contexts("prod"), new LabelExpression()))
                    .as("the data correction cannot be rolled back")
                    .isInstanceOf(LiquibaseException.class);
        }
    }

    /** A ready account export, published under its owner's export fence as the export worker publishes it. */
    private static void readyExport(PostgreSQLTestContainer.TestDatabase database, long account) {
        PracticeMigrationFixture.execute(
                database,
                "WITH fence AS MATERIALIZED (SELECT pg_advisory_xact_lock(hashtext('account-export-sources'),"
                        + " hashtext(CAST(" + account + " AS text)) & 63) AS taken)"
                        + " INSERT INTO account_export(account_id,status,expires_at,payload)"
                        + " SELECT " + account + ",'READY',now() + interval '1 day','\\x01' FROM fence");
    }
}
