package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
 * The upgrade gives each stored review item and feedback without a complete copy record the people whose words it may
 * hold, so a person's erasure decides it by its own rows at any age. Receipts that vouch name them where they exist, and
 * the workspace's earlier results where they do not. It does not call a record complete.
 */
@Tag("database")
class CopyRecordsNameTheirPeopleMigrationTest {
    private static final TestDatabase DATABASE =
            PostgreSQLTestContainer.createDatabase("copy_records_name_their_people");
    private static final String CHANGELOG = "db/changelog/next/20261216035521-fix-copy-records-name-their-people.xml";

    private static final String SCHEMA = """
            CREATE FUNCTION id(n int) RETURNS uuid LANGUAGE sql IMMUTABLE AS
                $$ SELECT ('00000000-0000-0000-0000-' || lpad(n::text, 12, '0'))::uuid $$;
            CREATE TABLE result (
                id uuid PRIMARY KEY, workspace_id bigint NOT NULL, recorded_at timestamptz NOT NULL,
                evidence_version smallint NOT NULL DEFAULT 1
            );
            CREATE TABLE review_item (
                workspace_id bigint NOT NULL, review_id uuid NOT NULL, practice_id bigint NOT NULL, item_id bigint NOT NULL,
                result_id uuid, job_id uuid, detail jsonb
            );
            CREATE TABLE review_item_copied_identity (
                workspace_id bigint NOT NULL, review_id uuid NOT NULL, practice_id bigint NOT NULL, item_id bigint NOT NULL,
                provider_type varchar(16) NOT NULL, provider_origin varchar(1024) NOT NULL, subject varchar(255) NOT NULL,
                team_id varchar(255)
            );
            CREATE TABLE feedback (
                id uuid PRIMARY KEY, workspace_id bigint NOT NULL, review_id uuid NOT NULL, created_at timestamptz NOT NULL,
                copied_identities_recorded boolean NOT NULL DEFAULT false
            );
            CREATE TABLE feedback_copied_identity (
                workspace_id bigint NOT NULL, feedback_id uuid NOT NULL, provider_type varchar(16) NOT NULL,
                provider_origin varchar(1024) NOT NULL, subject varchar(255) NOT NULL, team_id varchar(255)
            );
            CREATE TABLE person_evidence_copy (
                job_id uuid NOT NULL, workspace_id bigint NOT NULL, state varchar(24) NOT NULL, payload jsonb NOT NULL
            );
            """;

    /**
     * Result, review and job number n belong together. Result 1 has a complete record; 2 and 3 do not, and 3 lost its
     * job; 4 is from before the current result model; 5 is in another workspace.
     */
    private static final String ROWS = """
            INSERT INTO result VALUES
                (id(1), 10, '2026-11-02', 1), (id(2), 10, '2026-11-03', 1), (id(3), 10, '2026-11-04', 1),
                (id(4), 10, '2026-11-01', 0), (id(5), 11, '2026-11-01', 1);
            INSERT INTO review_item VALUES
                (10, id(1), 1, 1, id(1), id(1), '{"custody":{"complete":true,"sourceJobIds":[]}}'),
                (10, id(2), 1, 2, id(2), id(2), '{}'),
                (10, id(3), 1, 3, id(3), NULL,
                    jsonb_build_object('custody', jsonb_build_object('complete', false,
                        'sourceJobIds', jsonb_build_array(id(2), 'not-a-job')))),
                (10, id(4), 1, 4, id(4), NULL, '{}'),
                (11, id(5), 1, 5, id(5), id(5), '{}'),
                (10, id(7), 1, 7, NULL, id(7), '{}');
            INSERT INTO review_item_copied_identity VALUES
                (10, id(1), 1, 1, 'GITHUB', 'https://github.com', '42', NULL),
                (11, id(5), 1, 5, 'GITHUB', 'https://github.com', 'other-workspace', NULL);
            INSERT INTO person_evidence_copy VALUES
                (id(1), 10, 'READY', '{"dependencies":"COMPLETE","identities":[
                    {"providerType":"SLACK","providerOrigin":"https://slack.com","subject":"U7","teamId":"T1"}]}'),
                (id(1), 11, 'READY', '{"dependencies":"COMPLETE","identities":[
                    {"providerType":"GITHUB","providerOrigin":"https://github.com","subject":"elsewhere"}]}'),
                (id(2), 10, 'READY', '{"dependencies":"UNKNOWN","identities":[
                    {"providerType":"GITLAB","providerOrigin":"https://gitlab.com","subject":"9"},
                    {"providerType":"GITLAB","subject":"no-origin"}]}'),
                (id(7), 10, 'ERASED', '{}');
            INSERT INTO feedback VALUES
                (id(1), 10, id(1), '2026-11-10', false),
                (id(2), 10, id(2), '2026-11-10', false),
                (id(3), 10, id(3), '2026-11-02 12:00', false),
                (id(4), 10, id(1), '2026-11-10', true),
                (id(6), 10, id(6), '2026-11-10', false);
            INSERT INTO feedback_copied_identity VALUES (10, id(1), 'GITHUB', 'https://github.com', 'kept', NULL);
            """;

    @Test
    void shouldNameThePeopleWhoseWordsEachRecordWithoutACompleteOneMayHoldWhenTheChangelogRunsAgain() throws Exception {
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
                statement.execute("DELETE FROM databasechangelog WHERE id LIKE '1797337333864-%'");
                connection.commit();
                liquibase.update(contexts, labels);

                var items = """
                        SELECT workspace_id || ' ' || right(review_id::text, 1) || ' ' || provider_type || ' ' || subject
                        FROM review_item_copied_identity ORDER BY 1
                        """;
                var pieces = """
                        SELECT right(feedback_id::text, 1) || ' ' || provider_type || ' ' || subject || ' '
                            || COALESCE(team_id, '-') FROM feedback_copied_identity ORDER BY 1
                        """;
                assertThat(column(connection, items))
                        .as("1: complete; 2: its receipt and earlier results; 3: its source job's receipt and earlier"
                                + " results; 4: before the current result model; 5: another workspace; 7: no result")
                        .containsExactly(
                                "10 1 GITHUB 42",
                                "10 2 GITHUB 42",
                                "10 2 GITLAB 9",
                                "10 3 GITHUB 42",
                                "10 3 GITLAB 9",
                                "11 5 GITHUB other-workspace");
                assertThat(column(connection, pieces))
                        .as("1: a receipt that vouches; 2: a receipt with unknown dependencies; 3: a job that is gone,"
                                + " earlier results only; 4: a complete record; 6: no composing job")
                        .containsExactly(
                                "1 GITHUB kept -",
                                "1 SLACK U7 T1",
                                "2 GITHUB 42 -",
                                "2 GITLAB 9 -",
                                "3 GITHUB 42 -",
                                "6 GITHUB 42 -",
                                "6 GITLAB 9 -");
                assertThat(column(
                                connection, "SELECT right(id::text, 1) FROM feedback WHERE copied_identities_recorded"))
                        .containsExactly("4");
                assertThat(column(connection, "SELECT detail::text FROM review_item WHERE review_id = id(2)"))
                        .containsExactly("{}");

                assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG))
                        .hasStackTraceContaining("restore the verified pre-upgrade database backup");
                assertThat(column(connection, items))
                        .as("the stop removes no row")
                        .hasSize(6);
                assertThat(column(connection, pieces)).hasSize(7);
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
