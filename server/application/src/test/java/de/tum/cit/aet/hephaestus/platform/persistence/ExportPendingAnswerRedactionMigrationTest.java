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
 * #5668: an erasure's last step redacts every answer after a copying tool result in each workspace it selected. An
 * erasure admitted before this release did not expire the ready exports of the accounts with a conversation there, so the
 * upgrade expires them once. After it, the admission trigger, also on a resume, expires them, and so does a selection that
 * grows while the request stays stopped. The data correction stops a rollback.
 */
@Tag("database")
class ExportPendingAnswerRedactionMigrationTest {
    private static final String CHANGELOG = "-fix-export-withholds-pending-answer-redactions.xml";
    private static final String EXPORTS = "SELECT account_id || ':' || status FROM account_export"
            + " WHERE account_id IN (978003,978007) ORDER BY account_id, id";
    private static final String REQUEST = "00000000-0000-0000-0000-000000978091";

    @Test
    void shouldExpireTheReadyExportsOfTheAccountsInASelectedWorkspace() throws Exception {
        String name = "export_pending_answer_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        // The seed gives developer 978003 a conversation in workspace 978001, and developer 978007 none.
        NativePracticeFixture.seedFeedbackParent(owner);
        readyExport(owner, 978003);
        readyExport(owner, 978007);
        // A stopped erasure selected workspace 978001 for its last step; only developer 978003 has a conversation
        // there.
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO person_data_request(id,completed_json,counts_json,created_at,expires_at,state,version,
                    scope_json,selections_json)
                VALUES('%s','{}','{}',now(),now() + interval '1 day','FAILED',0,'{"identities":[]}',
                    '{"conversation_entry_tool_result_copy":{"rows":[{"columns":{"workspace_id":"978001","broad":"true",
                      "outline_sources":"[]","sandbox_ids":"[]"}}]}}');
                """.formatted(REQUEST));

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(owner, EXPORTS))
                    .as("only the export of the account with a conversation in the selected workspace expires")
                    .containsExactly("978003:EXPIRED", "978007:READY");

            // The other developer starts a conversation there, and the erasure resumes.
            conversation(owner, "00000000-0000-0000-0000-000000978052", 978007);
            PracticeMigrationFixture.execute(
                    owner, "UPDATE person_data_request SET state='ERASING' WHERE id='" + REQUEST + "'");
            assertThat(PracticeMigrationFixture.column(owner, EXPORTS))
                    .as("the resume expires the ready export of the account that has a conversation there now")
                    .containsExactly("978003:EXPIRED", "978007:EXPIRED");

            // An export still being generated at an admission is named too, so the admission waits for its fence.
            PracticeMigrationFixture.execute(
                    owner,
                    "INSERT INTO account_export(account_id,status,expires_at)"
                            + " VALUES (978003,'PROCESSING',now() + interval '1 day')");
            assertThat(PracticeMigrationFixture.column(
                            owner,
                            "SELECT CAST(o.account_id AS text) FROM public.erasure_export_owners((SELECT"
                                    + " CAST(selections_json AS jsonb) FROM person_data_request WHERE id='" + REQUEST
                                    + "')) AS o(account_id)"))
                    .contains("978003");

            // A resume that finds more of a person keeps the larger selection and stays FAILED.
            // The owners that the new selection names lose their ready exports then, not only on entry to ERASING.
            String refused = "00000000-0000-0000-0000-000000978092";
            PracticeMigrationFixture.execute(owner, """
                    INSERT INTO person_data_request(id,completed_json,counts_json,created_at,expires_at,state,version,
                        scope_json,selections_json)
                    VALUES('%s','{}','{}',now(),now() + interval '1 day','FAILED',0,'{"identities":[]}','{}');
                    """.formatted(refused));
            PracticeMigrationFixture.execute(owner, "DELETE FROM account_export WHERE account_id IN (978003,978007)");
            readyExport(owner, 978003);
            readyExport(owner, 978007);
            PracticeMigrationFixture.execute(
                    owner,
                    "UPDATE person_data_request SET state='FAILED', selections_json=selections_json WHERE id='"
                            + REQUEST + "'");
            assertThat(PracticeMigrationFixture.column(owner, EXPORTS))
                    .as("a stop that writes the same selection, as Hibernate writes every column, expires nothing")
                    .containsExactly("978003:READY", "978007:READY");
            PracticeMigrationFixture.execute(owner, """
                    UPDATE person_data_request SET selections_json =
                        '{"conversation_entry_tool_result_copy":{"rows":[{"columns":{"workspace_id":"978001",
                          "broad":"true","outline_sources":"[]","sandbox_ids":"[]"}}]}}'
                    WHERE id = '%s'
                    """.formatted(refused));
            assertThat(PracticeMigrationFixture.column(owner, EXPORTS))
                    .as("a refused resume that commits a larger selection expires the exports it now names")
                    .containsExactly("978003:EXPIRED", "978007:EXPIRED");

            assertThatThrownBy(() -> liquibase.rollback(1, new Contexts("prod"), new LabelExpression()))
                    .as("the data correction cannot be rolled back")
                    .isInstanceOf(LiquibaseException.class);
        }
    }

    private static void conversation(PostgreSQLTestContainer.TestDatabase database, String id, long account) {
        PracticeMigrationFixture.execute(
                database,
                "INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at)" + " VALUES ('" + id
                        + "',978001," + account + ",now(),now())");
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
