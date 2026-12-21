package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The upgrade moves the composition facts of reviews and jobs into the Mentor's record. Every value lands in it, a
 * review's acceptance time stays one per review, and a review whose job is gone keeps its acceptance time.
 */
@Tag("database")
class CompositionRecordMigrationTest {
    private static final TestDatabase DATABASE = PostgreSQLTestContainer.createDatabase("composition_record");
    private static final String CHANGELOG = "db/changelog/next/20261221144147-mentor-composition-record.xml";

    private static final String SCHEMA = """
            DO $$ BEGIN
                IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'hephaestus_app') THEN
                    CREATE ROLE hephaestus_app;
                END IF;
            END $$;
            CREATE FUNCTION public.current_owner_workspace() RETURNS bigint LANGUAGE sql STABLE AS
                $$ SELECT NULLIF(pg_catalog.current_setting('hephaestus.owner_workspace', true), '')::bigint $$;
            CREATE FUNCTION id(n int) RETURNS uuid LANGUAGE sql IMMUTABLE AS
                $$ SELECT ('00000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
            CREATE TABLE review (
                id uuid PRIMARY KEY, workspace_id bigint NOT NULL, public_review_at timestamptz,
                UNIQUE (id, workspace_id)
            );
            CREATE TABLE review_job (
                id uuid PRIMARY KEY, review_id uuid NOT NULL, workspace_id bigint NOT NULL,
                submitted_at timestamptz NOT NULL, public_review_digest varchar(64),
                practice_page_prepared_at timestamptz, conversation_prepared_at timestamptz,
                UNIQUE (id, workspace_id)
            );
            """;

    /**
     * Review n has job n. Review 1: a digest and an acceptance time. Review 2: two jobs with digests and one
     * acceptance time. Review 3: only private pieces. Review 4: an acceptance time and no job with a digest.
     * Review 5: nothing. Review 6: an acceptance time, no job at all.
     */
    private static final String ROWS = """
            INSERT INTO review VALUES
                (id(1), 10, '2026-12-01 10:00+00'), (id(2), 10, '2026-12-02 10:00+00'), (id(3), 10, NULL),
                (id(4), 10, '2026-12-04 10:00+00'), (id(5), 10, NULL), (id(6), 11, '2026-12-06 10:00+00');
            INSERT INTO review_job VALUES
                (id(1), id(1), 10, '2026-12-01 09:00+00', repeat('a', 64), '2026-12-01 10:01+00', NULL),
                (id(2), id(2), 10, '2026-12-02 09:00+00', repeat('b', 64), NULL, '2026-12-02 10:02+00'),
                (id(22), id(2), 10, '2026-12-02 11:00+00', repeat('c', 64), NULL, NULL),
                (id(3), id(3), 10, '2026-12-03 09:00+00', NULL, '2026-12-03 10:03+00', '2026-12-03 10:04+00'),
                (id(4), id(4), 10, '2026-12-04 09:00+00', NULL, NULL, NULL),
                (id(5), id(5), 10, '2026-12-05 09:00+00', NULL, NULL, NULL);
            """;

    @Test
    void shouldMoveEveryCompositionFactToTheRecordAndDropTheOldColumns() throws Exception {
        try (Connection connection =
                        DriverManager.getConnection(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password());
                var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute(SCHEMA);
            statement.execute(ROWS);
            connection.commit();

            var database =
                    DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
            try (Liquibase liquibase = new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database)) {
                liquibase.update(new Contexts("prod"), new LabelExpression());
            }

            try (Connection after =
                    DriverManager.getConnection(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password())) {
                assertMoved(after);
            }
        }
    }

    private static void assertMoved(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            assertThat(rows(connection, """
                    SELECT right(review_id::text, 2)::int || ' job ' || COALESCE(right(job_id::text, 2), '-')
                        || ' at ' || COALESCE(to_char(public_review_at AT TIME ZONE 'UTC', 'DD HH24:MI'), '-')
                        || ' digest ' || COALESCE(left(public_review_digest, 1), '-')
                        || ' page ' || COALESCE(to_char(practice_page_prepared_at AT TIME ZONE 'UTC', 'DD HH24:MI'), '-')
                        || ' talk ' || COALESCE(to_char(conversation_prepared_at AT TIME ZONE 'UTC', 'DD HH24:MI'), '-')
                    FROM composition_record ORDER BY review_id, job_id NULLS LAST
                    """))
                    .as("review 5 and its jobs hold nothing, so they have no row")
                    .containsExactly(
                            "1 job 01 at - digest a page 01 10:01 talk -",
                            "1 job - at 01 10:00 digest - page - talk -",
                            "2 job 02 at - digest b page - talk 02 10:02",
                            "2 job 22 at - digest c page - talk -",
                            "2 job - at 02 10:00 digest - page - talk -",
                            "3 job 03 at - digest - page 03 10:03 talk 03 10:04",
                            "4 job - at 04 10:00 digest - page - talk -",
                            "6 job - at 06 10:00 digest - page - talk -");
            assertThat(rows(connection, """
                    SELECT table_name || '.' || column_name FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name IN ('review', 'review_job')
                      AND column_name IN ('public_review_at', 'public_review_digest',
                                          'practice_page_prepared_at', 'conversation_prepared_at')
                    """)).as("the old columns are gone").isEmpty();

            statement.execute("DELETE FROM review_job WHERE id IN (id(1), id(2), id(3))");
            assertThat(rows(connection, """
                    SELECT right(review_id::text, 2) || ' ' || COALESCE(right(job_id::text, 2), '-')
                        || ' ' || COALESCE(to_char(public_review_at AT TIME ZONE 'UTC', 'DD'), '-')
                        || ' ' || COALESCE(left(public_review_digest, 1), '-')
                    FROM composition_record WHERE review_id IN (id(1), id(2), id(3))
                    ORDER BY review_id, job_id NULLS LAST
                    """))
                    .as("only review acceptance and the surviving job remain")
                    .containsExactly("01 - 01 -", "02 22 - c", "02 - 02 -");
            statement.execute("DELETE FROM review WHERE id = id(2)");
            assertThat(rows(connection, "SELECT id::text FROM composition_record WHERE review_id = id(2)"))
                    .isEmpty();
        }
    }

    private static List<String> rows(Connection connection, String sql) throws SQLException {
        var rows = new ArrayList<String>();
        try (var statement = connection.createStatement();
                var result = statement.executeQuery(sql)) {
            while (result.next()) rows.add(result.getString(1));
        }
        return rows;
    }
}
