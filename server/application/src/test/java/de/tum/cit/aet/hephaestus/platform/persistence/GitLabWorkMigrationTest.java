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

/** What the lists show of GitLab's work after its rows moved to GitLab's own tables. */
@Tag("database")
class GitLabWorkMigrationTest {
    private static final String CHANGELOG = "-refactor-gitlab-has-its-own-tables.xml";

    @Test
    void shouldListOnlyProvenWorkAndLeaveTheRestToTheNextRead() throws Exception {
        String name = "gitlab_work_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        // The author of a merge request that was never read whole (101), and of an issue without a note count (104),
        // can
        // be the person who edited a note. Nobody is known for the approval of 102.
        PracticeMigrationFixture.execute(database, """
                SET session_replication_role = 'replica';
                INSERT INTO workspace(id, slug, display_name, status) VALUES (1, 'gitlab-work', 'Work', 'ACTIVE');
                INSERT INTO connection(id, workspace_id, kind, credentials_associated_data, state, config, server_url, origin, gitlab_group_id)
                VALUES (20, 1, 'GITLAB', '20', 'ACTIVE', '{"mode":"GITLAB"}', 'https://gitlab.com', 'https://gitlab.com', 7);
                INSERT INTO "user"(id, native_id, provider_id, login, type) VALUES (11, 11, 2, 'author', 'USER');
                INSERT INTO repository(id, native_id, provider_id, name, name_with_owner, html_url, default_branch, visibility, is_archived, is_disabled, is_private)
                VALUES (1, 901, 2, 'a', 'group/a', 'https://gitlab.com/group/a', 'main', 'PRIVATE', false, false, true);
                INSERT INTO repository_to_monitor(id, workspace_id, native_id, generated_paths, connection_id, provider_id, name_with_owner)
                VALUES (5, 1, 901, '[]', 20, 2, 'group/a');
                INSERT INTO issue(id, native_id, provider_id, issue_type, number, repository_id, author_id, state, created_at, updated_at, title, html_url,
                    is_locked, authored_text_erased, hidden_as_confidential, retired, comments_count, read_whole_at, commits, review_decision)
                SELECT id, id, 2, type, id, 1, 11, 'OPEN', '2026-02-01', '2026-02-01', 'Title ' || id, 'https://gitlab.com/' || id, false, false, false, false,
                    notes, read, commits, decision
                FROM (VALUES (101, 'PULL_REQUEST', 0, NULL::timestamptz, 0, NULL), (102, 'PULL_REQUEST', 0, '2026-02-02', 1, 'APPROVED'),
                    (103, 'PULL_REQUEST', 0, '2026-02-02', 1, 'REVIEW_REQUIRED'), (106, 'PULL_REQUEST', 0, '2026-02-02', 1, 'CHANGES_REQUESTED'), (104, 'ISSUE', NULL, NULL, NULL, NULL), (105, 'ISSUE', 0, NULL, NULL, NULL))
                    AS work(id, type, notes, read, commits, decision);
                INSERT INTO pull_request_review(id, native_id, provider_id, pull_request_id, state, submitted_at, is_dismissed, authored_text_erased)
                VALUES (201, 201, 2, 102, 'APPROVED', '2026-02-01', false, false);
                INSERT INTO item(id, workspace_id, kind, source_id, source_tool) VALUES (1, 1, 'scm.repository', 1, 'GITLAB');
                INSERT INTO item_connection(item_id, workspace_id, connection_id, source_tool) VALUES (1, 1, 20, 'GITLAB');
                INSERT INTO item(id, workspace_id, kind, parent_id, source_id, source_tool)
                SELECT id, 1, CASE issue_type WHEN 'ISSUE' THEN 'scm.issue' ELSE 'scm.pull_request' END, 1, id, 'GITLAB' FROM issue;
                SET session_replication_role = 'origin';
                """);

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(database, """
                        SELECT concat_ws(' ', i.id, i.listed, i.title, i.status, (SELECT string_agg(p.role, ',') FROM item_person p
                            WHERE p.item_id = i.id)) FROM item i WHERE i.id > 100 ORDER BY i.id
                        """))
                .containsExactly(
                        "101 f",
                        "102 t Title 102 merge AUTHOR",
                        "103 t Title 103 open AUTHOR",
                        "104 f",
                        "105 t Title 105 no_reply AUTHOR",
                        // The person who asked for the changes was erased, so no reviewer is stored.
                        "106 t Title 106 changes AUTHOR");
        assertThat(
                        PracticeMigrationFixture.column(
                                database,
                                "SELECT concat_ws(' ', kind, iid, last_attempt_at = 'epoch') FROM gitlab.item_retry ORDER BY iid"))
                .containsExactly("MERGE_REQUEST 101 t", "ISSUE 104 t");
    }
}
