package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Tag("database")
class ActivityKindsMigrationTest {
    private static final String CHANGELOG = "-refactor-lean-activity.xml";
    private static final String CONTEXT = "prod";
    /** The kinds that this changelog keeps. A later one drops the table. */
    private static final List<String> KINDS = List.of(
            "PULL_REQUEST_OPENED",
            "PULL_REQUEST_MERGED",
            "PULL_REQUEST_CLOSED",
            "PULL_REQUEST_REOPENED",
            "PULL_REQUEST_READY",
            "PULL_REQUEST_DRAFTED",
            "REVIEW_APPROVED",
            "REVIEW_CHANGES_REQUESTED",
            "REVIEW_COMMENTED",
            "REVIEW_DISMISSED",
            "COMMENT_CREATED",
            "REVIEW_COMMENT_CREATED",
            "REVIEW_THREAD_RESOLVED",
            "REVIEW_THREAD_UNRESOLVED",
            "ISSUE_CREATED",
            "ISSUE_CLOSED",
            "ISSUE_REOPENED");

    @Test
    void shouldRemoveRetiredEventsAndKeepCurrentEventsInEachWorkspace() throws Exception {
        String name = "activity_kinds_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, CONTEXT, CHANGELOG);
        var source = new DriverManagerDataSource(owner.jdbcUrl(), owner.username(), owner.password());
        var jdbc = new JdbcTemplate(source);
        jdbc.update("""
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (981300, 'one', 'One', 'one', 'ORG', 'ACTIVE'),
                       (981301, 'two', 'Two', 'two', 'ORG', 'ACTIVE')
                """);
        for (String kind : KINDS) {
            insert(jdbc, 981300, kind);
            insert(jdbc, 981301, kind);
        }
        insert(jdbc, 981300, "COMMIT_CREATED");
        insert(jdbc, 981301, "ISSUE_TYPED");

        try (var connection = source.getConnection();
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);
        }

        for (long workspace : new long[] {981300, 981301}) {
            assertThat(jdbc.queryForList(
                            "SELECT event_type FROM activity_event WHERE workspace_id = ?", String.class, workspace))
                    .containsExactlyInAnyOrderElementsOf(KINDS);
        }
        assertThatThrownBy(() -> insert(jdbc, 981301, "COMMIT_CREATED"))
                .hasMessageContaining("ck_activity_event_event_type");
    }

    private static void insert(JdbcTemplate jdbc, long workspace, String kind) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO activity_event(id, event_key, event_type, workspace_id, occurred_at)
                VALUES (?, ?, ?, ?, now())
                """, id, id.toString(), kind, workspace);
    }
}
