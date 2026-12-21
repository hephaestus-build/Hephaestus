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
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

/**
 * #6504 and #6460: the upgrade names the comment of each edit that started and never confirmed, and ends the holds of
 * writes whose feedback is gone. A write whose place nobody knows keeps its hold.
 *
 * <p>The tables are a small copy of the real ones. The guard of the outbox is not a copy: the test reads its function
 * and its trigger from a database that the migration chain built up to this changelog, so the upgrade's update runs
 * through the guard that a server has.
 */
@Tag("database")
class UnprovenEditErasureMigrationTest {
    private static final String CHANGELOG_FILE = "-fix-unproven-edit-erasure.xml";
    private static final String CHANGELOG = "db/changelog/next/20261220220757" + CHANGELOG_FILE;

    private static final String SCHEMA = """
            CREATE FUNCTION id(n int) RETURNS uuid LANGUAGE sql IMMUTABLE AS
                $$ SELECT ('00000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
            CREATE TABLE feedback (id uuid PRIMARY KEY, workspace_id bigint NOT NULL, composition jsonb NOT NULL);
            CREATE TABLE feedback_copy (
                id uuid PRIMARY KEY, workspace_id bigint NOT NULL, feedback_id uuid NOT NULL, kind varchar(16) NOT NULL,
                position int NOT NULL, state varchar(16) NOT NULL, readback varchar(16), write_started_at timestamptz,
                posted_at timestamptz, external_ref text, external_url text
            );
            CREATE TABLE agent_action (
                id uuid PRIMARY KEY, workspace_id bigint, kind varchar(32) NOT NULL, lane_key text NOT NULL,
                idempotency_key text NOT NULL, delivery_key text NOT NULL DEFAULT '', state varchar(16) NOT NULL,
                subject_account_id bigint, native_recipient jsonb, max_attempts int NOT NULL DEFAULT 3,
                created_at timestamptz NOT NULL DEFAULT now(), stop_reason varchar(32), restore_outcome varchar(16),
                leased_until timestamptz, lease_epoch bigint NOT NULL DEFAULT 0, attempts int NOT NULL DEFAULT 0,
                payload jsonb, write_started_at timestamptz, uncertainty_resolution varchar(16),
                CONSTRAINT ck_agent_action_uncertainty_resolution CHECK (uncertainty_resolution IS NULL
                    OR uncertainty_resolution IN ('FOUND','ABSENT','REFUSED','RECONCILED'))
            );
            """;

    /** Copy n belongs to feedback n. Feedback 1 is posted; feedback 9 was deleted. */
    private static final String ROWS = """
            INSERT INTO feedback VALUES
                (id(1), 10, '{}'),
                (id(2), 10, jsonb_build_object('editOf', id(1)::text)),
                (id(3), 10, jsonb_build_object('editOf', id(9)::text)),
                (id(4), 10, '{}'),
                (id(5), 10, jsonb_build_object('editOf', id(1)::text)),
                (id(6), 10, jsonb_build_object('editOf', id(1)::text)),
                (id(7), 10, jsonb_build_object('restoreProvisional', jsonb_build_object(
                    id(7)::text, jsonb_build_object('nativeRef', 'restored-ref', 'url', 'https://example.test/restored')))),
                (id(8), 11, jsonb_build_object('editOf', id(1)::text));
            INSERT INTO feedback_copy VALUES
                (id(1), 10, id(1), 'SUMMARY', 0, 'POSTED', NULL, now(), now(), 'ref', 'https://example.test/posted'),
                (id(11), 10, id(1), 'LINE_NOTE', 1, 'POSTED', NULL, now(), now(), 'note', 'https://example.test/note'),
                (id(2), 10, id(2), 'SUMMARY', 0, 'WRITE_STARTED', 'UNKNOWN', now(), NULL, NULL, NULL),
                (id(12), 10, id(2), 'LINE_NOTE', 1, 'WRITE_STARTED', 'UNKNOWN', now(), NULL, NULL, NULL),
                (id(3), 10, id(3), 'SUMMARY', 0, 'WRITE_STARTED', 'UNKNOWN', now(), NULL, NULL, NULL),
                (id(4), 10, id(4), 'SUMMARY', 0, 'WRITE_STARTED', 'UNKNOWN', now(), NULL, NULL, NULL),
                (id(5), 10, id(5), 'SUMMARY', 0, 'FAILED', 'ABSENT', now(), NULL, NULL, NULL),
                (id(6), 10, id(6), 'SUMMARY', 0, 'PLANNED', NULL, NULL, NULL, NULL, NULL),
                (id(7), 10, id(7), 'SUMMARY', 0, 'WRITE_STARTED', 'UNKNOWN', now(), NULL, NULL, NULL),
                (id(8), 11, id(8), 'SUMMARY', 0, 'WRITE_STARTED', 'UNKNOWN', now(), NULL, NULL, NULL);
            INSERT INTO agent_action(id, workspace_id, kind, lane_key, idempotency_key, state, write_started_at) VALUES
                (id(1), 10, 'DELIVER_FEEDBACK', 'work-target:10:a', 'feedback:' || id(4) || ':1:POST', 'UNCERTAIN', now()),
                (id(2), 10, 'EDIT_FEEDBACK', 'work-target:10:a', 'feedback:' || id(9) || ':1:EDIT', 'UNCERTAIN', now()),
                (id(3), 11, 'DELIVER_FEEDBACK', 'work-target:11:a', 'feedback:' || id(4) || ':1:POST', 'UNCERTAIN', now()),
                (id(4), 10, 'DELIVER_FEEDBACK', 'work-target:10:a', 'feedback:' || id(9) || ':2:POST', 'EXECUTING', now()),
                (id(5), 10, 'RETRACT_FEEDBACK', 'work-target:10:a', 'feedback:' || id(9) || ':3:RETRACT', 'UNCERTAIN', now());
            INSERT INTO agent_action(id, workspace_id, kind, lane_key, idempotency_key, state, write_started_at,
                uncertainty_resolution) VALUES
                (id(6), 10, 'DELIVER_FEEDBACK', 'work-target:10:a', 'feedback:' || id(9) || ':0:POST', 'UNCERTAIN', now(), 'FOUND');
            """;

    @Test
    void shouldNameTheCommentsOfUnprovenEditsAndEndTheHoldsOfDeletedFeedback() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("unproven_edit_erasure");
        PracticeMigrationFixture.execute(database, SCHEMA + realGuard() + ROWS);

        assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                        database, "UPDATE agent_action SET uncertainty_resolution = 'FOUND' WHERE id = id(5)"))
                .as("the guard is in place: a retract takes no resolution")
                .hasMessageContaining("only an unresolved work copy accepts a resolution");

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        CHANGELOG,
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            liquibase.update(new Contexts("prod"), new LabelExpression());

            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT right(id::text, 2)::int || ' ' || edited_ref || ' ' || edited_url FROM feedback_copy
                    WHERE edited_ref IS NOT NULL ORDER BY id
                    """))
                    .as("not 3: its edited feedback is gone; 4: a first post; 5: proved absent; 6: not started;"
                            + " 8: the edited feedback is in another workspace")
                    .containsExactly(
                            "2 ref https://example.test/posted",
                            "7 restored-ref https://example.test/restored",
                            "12 note https://example.test/note");
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT right(id::text, 2)::int || ' ' || COALESCE(uncertainty_resolution, '-') FROM agent_action
                    ORDER BY id
                    """))
                    .as("2 and 3: no such feedback in the workspace; 4 still runs; 5 holds no work; 6 has its proof")
                    .containsExactly("1 -", "2 ERASED", "3 ERASED", "4 -", "5 -", "6 FOUND");
            assertThatThrownBy(() ->
                            PracticeMigrationFixture.execute(database, "UPDATE agent_action SET attempts = 1 WHERE id = id(2)"))
                    .as("the guard keeps an ended action as it is")
                    .hasMessageContaining("an ended action is immutable");

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT column_name::text FROM information_schema.columns
                    WHERE table_name = 'feedback_copy' AND column_name LIKE 'edited%'
                    """)).isEmpty();

            // The rollback of change set 5 updates no row, so the old check never tests the ended holds: the check is
            // NOT VALID, and a NOT VALID check tests only the rows that an insert or an update writes. The holds stay
            // ended because the guard refuses every update of an ended action. A later VALIDATE of the old check
            // would fail on them, and so would any update of them.
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT pg_get_constraintdef(oid) || ' validated=' || convalidated FROM pg_constraint
                    WHERE conname = 'ck_agent_action_uncertainty_resolution'
                    """)).singleElement().asString().doesNotContain("ERASED").endsWith("validated=false");
            assertThat(PracticeMigrationFixture.column(
                            database, "SELECT uncertainty_resolution FROM agent_action WHERE id IN (id(2), id(3))"))
                    .containsExactly("ERASED", "ERASED");
            assertThatThrownBy(() -> PracticeMigrationFixture.execute(
                            database,
                            "ALTER TABLE agent_action VALIDATE CONSTRAINT ck_agent_action_uncertainty_resolution"))
                    .hasMessageContaining("ck_agent_action_uncertainty_resolution");
            assertThatThrownBy(() ->
                            PracticeMigrationFixture.execute(database, "UPDATE agent_action SET attempts = 1 WHERE id = id(2)"))
                    .isInstanceOf(DataAccessException.class);
        }
    }

    /** The function and the trigger of the outbox guard as the chain left them before this changelog. */
    private static String realGuard() throws Exception {
        String name = "unproven_edit_erasure_chain_" + UUID.randomUUID().toString().replace("-", "");
        var chain = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(chain);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG_FILE);
        var definitions = PracticeMigrationFixture.column(owner, """
                SELECT pg_get_functiondef(oid) || ';' FROM pg_proc
                WHERE proname IN ('redact_role_change', 'guard_agent_action') ORDER BY proname DESC
                """);
        var trigger = PracticeMigrationFixture.column(owner, """
                SELECT pg_get_triggerdef(oid) || ';' FROM pg_trigger
                WHERE tgrelid = 'agent_action'::regclass AND tgname = 'agent_action_lifecycle'
                """);
        assertThat(definitions).hasSize(2);
        assertThat(trigger).hasSize(1);
        var sql = new StringBuilder();
        for (String statement : definitions) sql.append(statement).append('\n');
        for (String statement : trigger) sql.append(statement).append('\n');
        return sql.toString();
    }
}
