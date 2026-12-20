package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A team review pins a submitted version, so the change set removes each standing team setup of another item kind, also
 * on a rerun, and leaves every other setup as it was. A rollback stops and names the backup.
 */
@Tag("database")
class TeamSetupTeamKindsMigrationTest {
    private static final TestDatabase DATABASE = PostgreSQLTestContainer.createDatabase("team_setup_team_kinds");
    private static final String CHANGELOG = "db/changelog/next/20261202054915-feat-team-setup-team-kinds.xml";
    private static final Instant EARLIER = Instant.parse("2026-11-30T10:00:00Z");

    @Test
    void shouldRemoveOnlyStandingTeamSetupsOfAnotherKindWhenTheChangelogRunsAgain() throws Exception {
        try (Connection connection =
                        DriverManager.getConnection(DATABASE.jdbcUrl(), DATABASE.username(), DATABASE.password());
                var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("""
                    CREATE TABLE review_setup (
                        id uuid PRIMARY KEY, workspace_id bigint NOT NULL, item_kind varchar(64) NOT NULL,
                        removed_at timestamptz, request_key uuid
                    );
                    CREATE TABLE review_setup_team (setup_id uuid NOT NULL, workspace_id bigint NOT NULL, team_id uuid);
                    INSERT INTO review_setup (id, workspace_id, item_kind, removed_at) VALUES
                        ('00000000-0000-0000-0000-000000000001', 1, 'scm.pull_request', NULL),
                        ('00000000-0000-0000-0000-000000000002', 1, 'team.board', NULL),
                        ('00000000-0000-0000-0000-000000000003', 1, 'scm.pull_request', NULL),
                        ('00000000-0000-0000-0000-000000000004', 1, 'scm.issue', '2026-11-30T10:00:00Z');
                    INSERT INTO review_setup_team (setup_id, workspace_id, team_id) VALUES
                        ('00000000-0000-0000-0000-000000000001', 1, '00000000-0000-0000-0000-0000000000a1'),
                        ('00000000-0000-0000-0000-000000000002', 1, '00000000-0000-0000-0000-0000000000a1'),
                        ('00000000-0000-0000-0000-000000000004', 1, '00000000-0000-0000-0000-0000000000a2');
                    """);
            connection.commit();

            var database =
                    DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection));
            try (Liquibase liquibase = new Liquibase(CHANGELOG, new ClassLoaderResourceAccessor(), database)) {
                var contexts = new Contexts("prod");
                var labels = new LabelExpression();
                liquibase.update(contexts, labels);
                var removed = removedAt(connection, 1);
                // Liquibase commits a change set before its history row, so a stopped run applies it again.
                statement.execute("DELETE FROM databasechangelog");
                connection.commit();
                liquibase.update(contexts, labels);

                assertThat(removed).isNotNull();
                assertThat(removedAt(connection, 1)).isEqualTo(removed);
                assertThat(removedAt(connection, 2)).isNull();
                assertThat(removedAt(connection, 3)).isNull();
                assertThat(removedAt(connection, 4)).isEqualTo(EARLIER);

                assertThatThrownBy(() -> liquibase.rollback(1, contexts, labels))
                        .hasStackTraceContaining("Restore the database backup taken before this upgrade");
            }
        }
    }

    private static @Nullable Instant removedAt(Connection connection, int setup) throws SQLException {
        try (var select = connection.prepareStatement("SELECT removed_at FROM review_setup WHERE id = ?::uuid")) {
            select.setString(1, "00000000-0000-0000-0000-00000000000" + setup);
            try (var rows = select.executeQuery()) {
                assertThat(rows.next()).isTrue();
                var value = rows.getTimestamp(1);
                return value == null ? null : value.toInstant();
            }
        }
    }
}
