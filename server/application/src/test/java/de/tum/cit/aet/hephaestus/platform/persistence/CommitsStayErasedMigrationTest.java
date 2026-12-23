package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The upgrade marks the commits that an earlier erasure emptied, and the ones that still name an erased person. A live
 * commit that only looks a little like one of them gets no mark.
 */
@Tag("database")
class CommitsStayErasedMigrationTest {
    private static final String CHANGELOG = "-fix-commits-stay-erased.xml";

    /** One row for each case: the id, the message, the body, and the three marks. */
    private static final String COMMITS = """
        SELECT concat_ws(' ', id - 984100, '[' || message || ']', COALESCE(message_body, '-'),
            COALESCE(author_email, '-'), COALESCE(committer_email, '-'), COALESCE(author_id, 0) - 984010,
            CASE WHEN authored_text_erased THEN 'text' END, CASE WHEN author_erased THEN 'author' END,
            CASE WHEN committer_erased THEN 'committer' END)
        FROM git_commit WHERE id BETWEEN 984101 AND 984120 ORDER BY id
        """;

    @Test
    void shouldMarkWhatAnErasureLeftAndNoLiveCommit() throws Exception {
        String name = "commits_stay_erased_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        TestDatabase owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
            INSERT INTO identity_provider(id, type, server_url)
            VALUES (984001, 'GITHUB', 'https://github.stay-erased.example.test');
            INSERT INTO repository(id, native_id, provider_id, name, name_with_owner, is_archived, is_disabled,
                                   is_private, visibility)
            VALUES (984001, 1, 984001, 'repo', 'course/repo', false, false, false, 'PUBLIC');
            INSERT INTO "user"(id, native_id, provider_id, login, type)
            VALUES (984011, 11, 984001, 'erased-before', 'USER'), (984012, 12, 984001, 'live', 'USER'),
                   (984013, 13, 984001, 'erasure-stopped', 'USER');
            INSERT INTO git_commit(id, repository_id, sha, message, message_body, author_id, author_email, committer_id,
                                   committer_email, git_details_captured_at, authored_at, committed_at, additions,
                                   deletions, changed_files)
            SELECT 984100 + n, 984001, lpad(n::text, 40, '0'), message, body, author, author_email, committer,
                   committer_email, CASE WHEN captured THEN now() END, now(), now(), 0, 0, 0
            FROM (VALUES
                (1, '', NULL, NULL::bigint, NULL, 984012::bigint, 'live@x', true),
                (2, 'Headline', 'Body', 984012, 'live@x', NULL, NULL, true),
                (3, '', NULL, 984012, 'live@x', 984012, 'live@x', true),
                (4, 'Headline', 'Body', 984011, 'gone@x', 984012, 'live@x', true),
                (5, 'Headline', 'Body', 984012, 'live@x', 984011, 'gone@x', true),
                (6, 'Headline', 'Body', 984012, 'live@x', 984012, 'live@x', true),
                (7, 'Headline', 'Body', 984013, 'stopped@x', 984012, 'live@x', true),
                (11, 'Headline', NULL, NULL, NULL, NULL, 'live@x', true),
                (12, 'Headline', 'Body', 984012, 'live@x', NULL, NULL, false),
                (13, '', 'Body', NULL, 'live@x', NULL, 'live@x', true),
                (14, 'Headline', 'Body', NULL, 'nobody@x', NULL, 'nobody@x', true)
            ) AS kind(n, message, body, author, author_email, committer, committer_email, captured);
            INSERT INTO commit_contributor(commit_id, user_id, role, name, email, ordinal)
            VALUES (984101, NULL, 'AUTHOR', 'Gone', 'gone@x', 0), (984106, 984011, 'CO_AUTHOR', 'Gone', 'gone@x', 1),
                   (984106, 984012, 'AUTHOR', 'Live', 'live@x', 0), (984114, NULL, 'AUTHOR', 'Nobody', 'nobody@x', 0);
            INSERT INTO person_data_request(id, state, counts_json, completed_json, created_at, expires_at, version)
            VALUES ('00000000-0000-0000-0000-000000984013', 'FAILED', '{}', '{}', now(), now() + interval '2 days', 0);
            INSERT INTO identity_restriction(id, provider_id, provider_user_key, provider_team_id, kind,
                                             active_request_id)
            VALUES (gen_random_uuid(), 984001, '11', '', 'ERASED', NULL),
                   (gen_random_uuid(), 984001, '13', '', 'ERASED', '00000000-0000-0000-0000-000000984013')
            """);

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(owner, COMMITS))
                    .containsExactly(
                            "1 [] - - live@x -984010 text author",
                            "2 [Headline] Body live@x - 2 committer",
                            "3 [] - live@x live@x 2 text",
                            "4 [] - - live@x -984010 text author",
                            "5 [Headline] Body live@x - 2 committer",
                            "6 [] - live@x live@x 2 text",
                            // The request that stopped erases this one itself.
                            "7 [Headline] Body stopped@x live@x 3",
                            // A message, no capture, a body, or an email each says that no erasure emptied the row.
                            "11 [Headline] - - live@x -984010",
                            "12 [Headline] Body live@x - 2",
                            "13 [] Body live@x live@x -984010",
                            "14 [Headline] Body nobody@x nobody@x -984010");
            assertThat(PracticeMigrationFixture.column(
                            owner,
                            "SELECT commit_id - 984100 || ' ' || role || ' ' || email FROM commit_contributor"
                                    + " WHERE commit_id BETWEEN 984101 AND 984120 ORDER BY 1"))
                    .containsExactly("14 AUTHOR nobody@x", "6 AUTHOR live@x");
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining("restore the verified pre-upgrade database backup");
        }
    }
}
