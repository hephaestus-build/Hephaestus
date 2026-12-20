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
 * #6506: the upgrade gives stored feedback the people whose words it may contain. Receipts name them where they exist,
 * and the workspace's earlier results where they do not. It does not call that record complete.
 */
@Tag("database")
class FeedbackCopiedIdentitiesMigrationTest {
    private static final TestDatabase DATABASE = PostgreSQLTestContainer.createDatabase("feedback_copied_identities");
    private static final String CHANGELOG = "db/changelog/next/20261215034024-fix-feedback-copied-identities.xml";

    private static final String SCHEMA = """
            CREATE FUNCTION id(n int) RETURNS uuid LANGUAGE sql IMMUTABLE AS
                $$ SELECT ('00000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
            CREATE TABLE feedback (
                id uuid PRIMARY KEY, workspace_id bigint NOT NULL, review_id uuid NOT NULL,
                created_at timestamptz NOT NULL, UNIQUE (id, workspace_id)
            );
            CREATE TABLE feedback_basis (feedback_id uuid NOT NULL, result_id uuid NOT NULL, workspace_id bigint NOT NULL);
            CREATE TABLE result (id uuid PRIMARY KEY, workspace_id bigint NOT NULL, recorded_at timestamptz NOT NULL);
            CREATE TABLE review_item (
                workspace_id bigint NOT NULL, review_id uuid NOT NULL, practice_id bigint NOT NULL, item_id bigint NOT NULL,
                result_id uuid, job_id uuid
            );
            CREATE TABLE review_item_copied_identity (
                workspace_id bigint NOT NULL, review_id uuid NOT NULL, practice_id bigint NOT NULL, item_id bigint NOT NULL,
                provider_type varchar(16) NOT NULL, provider_origin varchar(1024) NOT NULL, subject varchar(255) NOT NULL,
                team_id varchar(255)
            );
            CREATE TABLE person_evidence_copy (
                job_id uuid NOT NULL, workspace_id bigint NOT NULL, state varchar(24) NOT NULL, payload jsonb NOT NULL
            );
            """;

    /**
     * Review, result, job and feedback number n belong together. Two problems of one result are two basis rows.
     * Workspace 10 has more people than one part of the bit array holds. Numbers above 20 belong to workspace 11.
     */
    private static final String ROWS = """
            INSERT INTO result SELECT id(n), 10, timestamptz '2026-11-01' + n * interval '1 day' FROM generate_series(1, 14) n;
            INSERT INTO review_item SELECT 10, id(n), 1, n, id(n), id(n) FROM generate_series(1, 14) n;
            UPDATE review_item SET job_id = NULL WHERE review_id = id(3);
            INSERT INTO feedback SELECT id(n), 10, id(n), timestamptz '2026-11-01' + n * interval '1 day'
                FROM generate_series(1, 14) n;
            INSERT INTO feedback_basis SELECT id(n), id(n), 10 FROM generate_series(1, 5) n, generate_series(1, 2);
            INSERT INTO feedback_basis VALUES (id(14), id(6), 10);
            INSERT INTO person_evidence_copy VALUES
                (id(1), 10, 'READY', '{"identities":[
                    {"providerType":"GITHUB","providerOrigin":"https://github.com","subject":"42","teamId":null},
                    {"providerType":"SLACK","providerOrigin":"https://slack.com","subject":"U7","teamId":"T1"}]}'),
                (id(1), 10, 'READY', '{"identities":[
                    {"providerType":"GITHUB","providerOrigin":"https://github.com","subject":"42"}]}'),
                (id(1), 11, 'READY', '{"identities":[
                    {"providerType":"GITHUB","providerOrigin":"https://github.com","subject":"other-workspace"}]}'),
                (id(2), 10, 'READY', jsonb_build_object('identities', '[]'::jsonb, 'copiedJobs', jsonb_build_array(id(1)))),
                (id(4), 10, 'ERASED', '{"identities":[
                    {"providerType":"GITHUB","providerOrigin":"https://github.com","subject":"erased"}]}'),
                (id(5), 10, 'READY', '{}'),
                (id(6), 10, 'READY', '{"identities":[
                    {"providerType":"GITLAB","providerOrigin":"https://gitlab.com","subject":"9"}]}'),
                (id(7), 10, 'READY', jsonb_build_object('copiedJobs', jsonb_build_array(id(2)))),
                (id(8), 10, 'READY', jsonb_build_object('copiedJobs', jsonb_build_array(id(4), id(7), id(9)))),
                (id(9), 10, 'READY', jsonb_build_object('copiedJobs', jsonb_build_array(id(8)))),
                (id(10), 10, 'READY', jsonb_build_object('identities', (SELECT jsonb_agg(jsonb_build_object(
                    'providerType', 'GITHUB', 'providerOrigin', 'https://github.com', 'subject', 'many-' || p))
                    FROM generate_series(1, 70) p))),
                (id(11), 10, 'READY', jsonb_build_object('copiedJobs', jsonb_build_array(id(10)))),
                (id(12), 10, 'READY', jsonb_build_object('copiedJobs', jsonb_build_array(id(99)))),
                (id(14), 10, 'READY', '{}');
            INSERT INTO review_item_copied_identity VALUES
                (10, id(1), 1, 1, 'GITHUB', 'https://github.com', '42', NULL),
                (10, id(5), 1, 5, 'GITHUB', 'https://github.com', 'later', NULL),
                (11, id(1), 1, 1, 'GITHUB', 'https://github.com', 'other-workspace', NULL),
                (11, id(22), 1, 22, 'GITHUB', 'https://github.com', 'other-earlier', NULL),
                (11, id(22), 1, 22, 'GITHUB', 'https://github.com', '42', NULL);
            INSERT INTO result SELECT id(n), 11, '2026-11-01' FROM generate_series(21, 22) n;
            INSERT INTO review_item VALUES (11, id(21), 1, 21, id(21), id(1)), (11, id(22), 1, 22, id(22), NULL);
            INSERT INTO feedback SELECT id(n), 11, id(n), '2026-11-02' FROM generate_series(21, 22) n;
            """;

    @Test
    void shouldNameThePeopleWhoseWordsStoredFeedbackMayContainWhenTheChangelogRunsAgain() throws Exception {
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
                var contexts = new Contexts("prod");
                var labels = new LabelExpression();
                liquibase.update(contexts, labels);
                // Liquibase commits a change set before its history row, so a stopped run applies it again.
                statement.execute("DELETE FROM databasechangelog WHERE id = '1797273898461-6'");
                connection.commit();
                liquibase.update(contexts, labels);
                assertThat(column(connection, "SELECT id FROM databasechangelog WHERE id = '1797273898461-6'"))
                        .as("the second run applied the change set again")
                        .hasSize(1);
                // A database that ran the statement of 1.0.0-rc.30 has its checksum, and stays valid.
                statement.execute("UPDATE databasechangelog SET md5sum = '9:6e988581073d4e40b8de9b3b9d6ebdac'"
                        + " WHERE id = '1797273898461-6'");
                connection.commit();
                liquibase.validate();
                liquibase.update(contexts, labels);

                assertThat(column(connection, """
                        SELECT right(feedback_id::text, 2)::int || ' ' || provider_type || ' ' || subject || ' '
                            || COALESCE(team_id, '-') FROM feedback_copied_identity
                        WHERE feedback_id NOT IN (id(10), id(11)) ORDER BY feedback_id, provider_type, subject
                        """))
                        .as("1 and 6: own receipts; 2: the receipt of a copied job; 3: no job; 4: an erased receipt;"
                                + " 5: a receipt without people; 7: two copies back; 8 and 9 copied each other and an erased"
                                + " receipt; 12: a copied job without a receipt; 13: its own job has no receipt; 14: the"
                                + " receipt of a result that it cites; 21 and 22: only people of their own workspace")
                        .containsExactly(
                                "1 GITHUB 42 -",
                                "1 SLACK U7 T1",
                                "2 GITHUB 42 -",
                                "2 SLACK U7 T1",
                                "3 GITHUB 42 -",
                                "4 GITHUB 42 -",
                                "6 GITLAB 9 -",
                                "7 GITHUB 42 -",
                                "7 SLACK U7 T1",
                                "8 GITHUB 42 -",
                                "8 GITHUB later -",
                                "8 SLACK U7 T1",
                                "9 GITHUB 42 -",
                                "9 GITHUB later -",
                                "9 SLACK U7 T1",
                                "12 GITHUB 42 -",
                                "12 GITHUB later -",
                                "13 GITHUB 42 -",
                                "13 GITHUB later -",
                                "14 GITLAB 9 -",
                                "21 GITHUB other-workspace -",
                                "22 GITHUB 42 -",
                                "22 GITHUB other-earlier -");
                assertThat(column(connection, """
                        SELECT right(feedback_id::text, 2) || ' ' || count(*) || ' '
                            || count(DISTINCT subject) FILTER (WHERE subject LIKE 'many-%') FROM feedback_copied_identity
                        WHERE feedback_id IN (id(10), id(11)) GROUP BY feedback_id ORDER BY feedback_id
                        """))
                        .as("10: each of 70 people once; 11: the same people, behind a copied job")
                        .containsExactly("10 70 70", "11 70 70");
                assertThat(column(connection, "SELECT id::text FROM feedback WHERE copied_identities_recorded"))
                        .isEmpty();

                PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
                assertThat(column(connection, "SELECT to_regclass('public.feedback_copied_identity')::text"))
                        .as("the rollback removes the record")
                        .singleElement()
                        .isNull();
                assertThat(column(connection, """
                        SELECT column_name::text FROM information_schema.columns
                        WHERE table_name = 'feedback' AND column_name = 'copied_identities_recorded'
                        """)).isEmpty();
            }
        }
    }

    private static List<String> column(Connection connection, String query) throws SQLException {
        try (var select = connection.prepareStatement(query);
                var rows = select.executeQuery()) {
            var values = new ArrayList<String>();
            while (rows.next()) values.add(rows.getString(1));
            return values;
        }
    }
}
