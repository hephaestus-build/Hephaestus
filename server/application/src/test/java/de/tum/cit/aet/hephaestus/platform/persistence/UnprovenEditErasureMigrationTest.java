package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * #6504 and #6460: the upgrade names the comment of each edit that started and never confirmed, and ends the holds of
 * writes whose feedback is gone. A write whose place nobody knows keeps its hold.
 */
@Tag("database")
class UnprovenEditErasureMigrationTest {
    private static final String CHANGELOG = "db/changelog/next/20261220220757-fix-unproven-edit-erasure.xml";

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
                idempotency_key text NOT NULL, state varchar(16) NOT NULL, write_started_at timestamptz,
                uncertainty_resolution varchar(16),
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
            INSERT INTO agent_action VALUES
                (id(1), 10, 'DELIVER_FEEDBACK', 'work-target:10:a', 'feedback:' || id(4) || ':1:POST', 'UNCERTAIN', now()),
                (id(2), 10, 'EDIT_FEEDBACK', 'work-target:10:a', 'feedback:' || id(9) || ':1:EDIT', 'UNCERTAIN', now()),
                (id(3), 11, 'DELIVER_FEEDBACK', 'work-target:11:a', 'feedback:' || id(4) || ':1:POST', 'UNCERTAIN', now()),
                (id(4), 10, 'DELIVER_FEEDBACK', 'work-target:10:a', 'feedback:' || id(9) || ':2:POST', 'EXECUTING', now()),
                (id(5), 10, 'RETRACT_FEEDBACK', 'work-target:10:a', 'feedback:' || id(9) || ':3:RETRACT', 'UNCERTAIN', now());
            INSERT INTO agent_action VALUES
                (id(6), 10, 'DELIVER_FEEDBACK', 'work-target:10:a', 'feedback:' || id(9) || ':0:POST', 'UNCERTAIN', now(), 'FOUND');
            """;

    @Test
    void shouldNameTheCommentsOfUnprovenEditsAndEndTheHoldsOfDeletedFeedback() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("unproven_edit_erasure");
        PracticeMigrationFixture.execute(database, SCHEMA + ROWS);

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

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT column_name::text FROM information_schema.columns
                    WHERE table_name = 'feedback_copy' AND column_name LIKE 'edited%'
                    """)).isEmpty();
        }
    }
}
