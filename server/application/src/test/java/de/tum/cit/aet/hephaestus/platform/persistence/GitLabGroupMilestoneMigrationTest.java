package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** A GitLab project with a milestone reads all its items once more, and no other project does. */
@Tag("database")
class GitLabGroupMilestoneMigrationTest {

    private static final String CHANGELOG = "-fix-gitlab-group-milestones.xml";

    @Test
    void shouldMoveOnlyTheWatermarksOfSyncedProjectsWithAMilestoneBack() throws Exception {
        String name = "gitlab_group_milestones_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (979601, 'milestones-course', 'Milestones course', 'milestones-course', 'ORG', 'ACTIVE'),
                       (979602, 'milestones-hub', 'Milestones hub', 'milestones-hub', 'ORG', 'ACTIVE');
                INSERT INTO identity_provider(id, type, server_url)
                VALUES (979601, 'GITLAB', 'https://gitlab.example.test'),
                       (979602, 'GITHUB', 'https://github.example.test');
                INSERT INTO connection(id, workspace_id, kind, credentials_associated_data, state, server_url, origin,
                                       gitlab_group_id, github_installation_id, config)
                VALUES (979601, 979601, 'GITLAB', 'test', 'ACTIVE', 'https://gitlab.example.test',
                        'https://gitlab.example.test', 979601, NULL, '{"mode":"GITLAB"}'),
                       (979602, 979602, 'GITHUB', 'test', 'ACTIVE', 'https://github.example.test',
                        'https://github.example.test', NULL, 979602, '{"mode":"GITHUB_APP","enabledStreams":[]}');
                INSERT INTO repository(id, native_id, provider_id, name, name_with_owner, is_archived, is_disabled,
                                       is_private, visibility, last_sync_at)
                VALUES (979611, 979611, 979601, 'planned', 'course/planned', false, false, true, 'PRIVATE', '2026-12-01Z'),
                       (979612, 979612, 979601, 'plain', 'course/plain', false, false, true, 'PRIVATE', '2026-12-01Z'),
                       (979613, 979613, 979601, 'new', 'course/new', false, false, true, 'PRIVATE', NULL),
                       (979614, 979614, 979602, 'hub', 'hub/planned', false, false, true, 'PRIVATE', '2026-12-01Z');
                INSERT INTO repository_to_monitor(id, workspace_id, generated_paths, name_with_owner, native_id,
                                                  issues_synced_at, pull_requests_synced_at, issue_recent_cursor,
                                                  issue_recent_window_start, pull_request_recent_cursor,
                                                  pull_request_recent_window_start)
                VALUES (979621, 979601, '[]', 'course/planned', 979611, '2026-12-01Z', NULL, 'page-2', '2026-12-02Z', 'page-3',
                        '2026-12-02Z'),
                       (979622, 979601, '[]', 'course/plain', 979612, '2026-12-01Z', '2026-12-01Z', 'page-2', '2026-12-02Z',
                        'page-3', '2026-12-02Z'),
                       (979623, 979601, '[]', 'course/new', 979613, NULL, NULL, NULL, NULL, NULL, NULL),
                       (979624, 979602, '[]', 'hub/planned', 979614, '2026-12-01Z', '2026-12-01Z', 'page-2', '2026-12-02Z',
                        'page-3', '2026-12-02Z'),
                       (979625, 979602, '[]', 'course/planned', 979611, '2026-12-01Z', '2026-12-01Z', 'page-2',
                        '2026-12-02Z', 'page-3', '2026-12-02Z');
                INSERT INTO milestone(native_id, provider_id, repository_id, number, state, title, html_url, created_at,
                                      open_issues_count, closed_issues_count)
                VALUES (979631, 979601, 979611, 1, 'OPEN', 'M1', 'https://gitlab.example.test/m1', '2026-03-01Z', 0, 0),
                       (979634, 979601, 979613, 1, 'OPEN', 'M1', 'https://gitlab.example.test/m1', '2026-03-01Z', 0, 0),
                       (979635, 979602, 979614, 1, 'OPEN', 'M1', 'https://github.example.test/m1', '2026-03-01Z', 0, 0);
                """);

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(owner, """
                        SELECT concat_ws(' ', name_with_owner,
                                   COALESCE(to_char(issues_synced_at AT TIME ZONE 'UTC', 'YYYY-MM-DD'), 'never'),
                                   COALESCE(to_char(pull_requests_synced_at AT TIME ZONE 'UTC', 'YYYY-MM-DD'), 'never'),
                                   issue_recent_cursor, pull_request_recent_cursor)
                        FROM repository_to_monitor WHERE id BETWEEN 979621 AND 979625 ORDER BY id
                        """))
                .containsExactly(
                        "course/planned 2000-01-01 2000-01-01",
                        "course/plain 2026-12-01 2026-12-01 page-2 page-3",
                        "course/new never never",
                        "hub/planned 2026-12-01 2026-12-01 page-2 page-3",
                        "course/planned 2026-12-01 2026-12-01 page-2 page-3");
    }
}
