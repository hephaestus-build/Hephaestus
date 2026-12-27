package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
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
 * The upgrade gives captured work to its job and copy. The files that the last release recorded for an attempt go, and
 * the job, its assignments and its results stay and name no copy.
 */
@Tag("database")
class CapturedWorkByCopyMigrationTest {
    private static final TestDatabase DATABASE = PostgreSQLTestContainer.createDatabase("captured_work_by_copy");
    private static final String CHANGELOG = "db/changelog/next/20261227045846-feat-review-keeps-captured-work.xml";

    private static final String SCHEMA = """
            CREATE FUNCTION id(n int) RETURNS uuid LANGUAGE sql IMMUTABLE AS
                $$ SELECT ('00000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
            CREATE TABLE person_evidence_copy (
                id uuid PRIMARY KEY, workspace_id bigint NOT NULL, job_id uuid NOT NULL,
                CONSTRAINT uk_person_evidence_copy_workspace UNIQUE (id, workspace_id)
            );
            CREATE TABLE review_job (id uuid PRIMARY KEY, workspace_id bigint NOT NULL, status varchar(16) NOT NULL);
            CREATE TABLE review_item (review_id uuid PRIMARY KEY, job_id uuid);
            CREATE TABLE result (id uuid PRIMARY KEY, job_id uuid);
            CREATE TABLE review_attempt_input (
                id uuid PRIMARY KEY, workspace_id bigint NOT NULL, job_id uuid NOT NULL, attempt integer NOT NULL,
                run_id uuid NOT NULL, path varchar(1024) NOT NULL, sha256 varchar(64) NOT NULL,
                permissions varchar(9) NOT NULL, content bytea NOT NULL, created_at timestamptz DEFAULT now() NOT NULL,
                CONSTRAINT ck_review_attempt_input_shape
                    CHECK (attempt >= 0 AND length(path) > 0 AND sha256 ~ '^[0-9a-f]{64}$'),
                CONSTRAINT uk_review_attempt_input_path UNIQUE (job_id, attempt, run_id, path)
            );
            CREATE INDEX idx_review_attempt_input_job ON review_attempt_input (workspace_id, job_id, attempt);
            """;

    /** One open review with a finished practice, as the last release wrote it. */
    private static final String ROWS = """
            INSERT INTO review_job VALUES (id(1), 10, 'QUEUED');
            INSERT INTO person_evidence_copy VALUES (id(5), 10, id(1)), (id(6), 10, id(1));
            INSERT INTO review_item VALUES (id(2), id(1));
            INSERT INTO result VALUES (id(3), id(1));
            INSERT INTO review_attempt_input(id, workspace_id, job_id, attempt, run_id, path, sha256, permissions, content)
                VALUES (id(4), 10, id(1), 0, id(9), 'INDEX.json', repeat('a', 64), 'r--------', '{}');
            """;

    @Test
    void shouldLeaveNoFileOfAnAttemptAndKeepTheOpenReview() throws Exception {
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
        }

        try (Connection after =
                        DriverManager.getConnection(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password());
                var statement = after.createStatement()) {
            assertThat(rows(statement, "SELECT path FROM review_attempt_input")).isEmpty();
            assertThat(rows(statement, """
                    SELECT 'job ' || (evidence_copy_id IS NULL) FROM review_job
                    UNION ALL SELECT 'item ' || (evidence_copy_id IS NULL) FROM review_item
                    UNION ALL SELECT 'result ' || (evidence_copy_id IS NULL) FROM result
                    """)).containsExactly("job true", "item true", "result true");

            // Two copies of one job hold the same path; one copy holds it once, and only a copy that exists holds any.
            record(statement, 11, 5);
            record(statement, 12, 6);
            assertThatThrownBy(() -> record(statement, 13, 6)).hasMessageContaining("uk_review_attempt_input_path");
            assertThatThrownBy(() -> record(statement, 14, 7)).hasMessageContaining("sfk_review_attempt_input_copy");
        }
    }

    private static void record(Statement statement, int id, int copy) throws SQLException {
        statement.execute(
                "INSERT INTO review_attempt_input(id,workspace_id,job_id,copy_id,path,sha256,permissions,content)"
                        + " VALUES (id(" + id + "),10,id(1),id(" + copy
                        + "),'INDEX.json',repeat('b',64),'r--------','{}')");
    }

    private static List<String> rows(Statement statement, String query) throws SQLException {
        var rows = new ArrayList<String>();
        try (var found = statement.executeQuery(query)) {
            while (found.next()) rows.add(found.getString(1));
        }
        return rows;
    }
}
