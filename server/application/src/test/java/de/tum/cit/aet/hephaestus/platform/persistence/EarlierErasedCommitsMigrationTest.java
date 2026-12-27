package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Objects;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The upgrade marks the commits that an earlier erasure emptied, and the ones that still name an erased person. A live
 * commit that only looks a little like one of them gets no mark.
 */
@Tag("database")
class EarlierErasedCommitsMigrationTest {
    private static final String CHANGELOG = "-fix-earlier-erased-commits.xml";

    /** One row for each case: the id, the message, the body, each actor's link and email, the signer, and the marks. */
    private static final String COMMITS = """
        SELECT concat_ws(' ', id - 984100, '[' || message || ']', COALESCE(message_body, '-'),
            CASE author_id WHEN 984012 THEN 'live' WHEN 984013 THEN 'stopped' WHEN 984014 THEN 'running'
                ELSE author_id::text END,
            COALESCE(author_email, '-'),
            CASE committer_id WHEN 984012 THEN 'live' ELSE committer_id::text END, COALESCE(committer_email, '-'),
            'signer=' || signature_signer_login,
            CASE WHEN authored_text_erased THEN 'text' END, CASE WHEN author_erased THEN 'author' END,
            CASE WHEN committer_erased THEN 'committer' END)
        FROM git_commit WHERE id BETWEEN 984101 AND 984140 ORDER BY id
        """;

    /** The release upgrade test runs the seed on the first release that can upgrade, and on one that has the marks. */
    @ParameterizedTest
    @ValueSource(strings = {"baseline", "after"})
    void shouldRemoveOnlyTheErasedPersonsPartOfTheSeededCommits(String release) throws Exception {
        TestDatabase owner = database();
        if (release.equals("baseline")) {
            try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                    var liquibase = liquibase(connection)) {
                liquibase.update("1.0.0-baseline", new Contexts("prod"), new LabelExpression());
            }
        } else {
            PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        }
        PracticeMigrationFixture.execute(owner, file("earlier-erased-commits.seed.sql"));

        PostgreSQLTestContainer.migrateDatabase(owner, "prod");

        PracticeMigrationFixture.execute(owner, file("earlier-erased-commits.expect.sql"));
    }

    @Test
    void shouldMarkWhatAnErasureLeftAndNoLiveCommit() throws Exception {
        TestDatabase owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
            INSERT INTO identity_provider(id, type, server_url)
            VALUES (984001, 'GITHUB', 'https://github.stay-erased.example.test');
            INSERT INTO repository(id, native_id, provider_id, name, name_with_owner, is_archived, is_disabled,
                                   is_private, visibility)
            VALUES (984001, 1, 984001, 'repo', 'course/repo', false, false, false, 'PUBLIC');
            INSERT INTO "user"(id, native_id, provider_id, login, type)
            VALUES (984011, 11, 984001, 'erased-before', 'USER'), (984012, 12, 984001, 'live', 'USER'),
                   (984013, 13, 984001, 'erasure-stopped', 'USER'), (984014, 14, 984001, 'erasure-runs', 'USER');
            INSERT INTO git_commit(id, repository_id, sha, message, message_body, author_id, author_email, committer_id,
                                   committer_email, git_details_captured_at, authored_at, committed_at, additions,
                                   deletions, changed_files)
            SELECT 984100 + n, 984001, lpad(n::text, 40, '0'), message, body, author, author_email, committer,
                   committer_email, CASE WHEN captured THEN now() END, now(), now(), 0, 0,
                   CASE n WHEN 24 THEN 0 ELSE 1 END
            FROM (VALUES
                (1, '', NULL, NULL::bigint, NULL, 984012::bigint, 'live@x', true),
                (2, 'Headline', 'Body', 984012, 'live@x', NULL, NULL, true),
                (3, '', NULL, 984012, 'live@x', 984012, 'live@x', true),
                (4, 'Headline', 'Body', 984011, 'gone@x', 984012, 'live@x', true),
                (5, 'Headline', 'Body', 984012, 'live@x', 984011, 'gone@x', true),
                (6, 'Headline', 'Body', 984012, 'live@x', 984012, 'live@x', true),
                (7, 'Headline', 'Body', 984013, 'stopped@x', 984012, 'live@x', true),
                (8, 'Headline', 'Body', 984013, 'stopped@x', 984011, 'gone@x', true),
                (9, 'Headline', 'Body', NULL, 'Gone@x', 984012, 'live@x', true),
                (11, 'Headline', NULL, NULL, NULL, NULL, 'live@x', true),
                (12, 'Headline', 'Body', 984012, 'live@x', NULL, NULL, false),
                (13, '', 'Body', NULL, 'live@x', NULL, 'live@x', true),
                (14, 'Headline', 'Body', NULL, 'nobody@x', NULL, 'nobody@x', true),
                (15, 'Headline', 'Body', 984012, 'live@x', 984012, 'live@x', true),
                (16, 'Headline', 'Body', NULL, 'other@x', NULL, 'other@x', true),
                (17, 'Headline', 'Body', 984012, 'live@x', NULL, 'Gone@x', true),
                (18, 'Headline', 'Body', 984012, 'live@x', 984012, 'live@x', true),
                (19, 'Headline', 'Body', 984012, 'Gone@x', 984012, 'live@x', true),
                (20, 'Headline', 'Body', 984012, 'live@x', 984012, 'gone@x', true),
                (21, '', NULL, 984011, 'gone@x', 984012, 'live@x', true),
                (22, '', NULL, 984012, 'live@x', 984012, 'live@x', true),
                (23, '', NULL, 984012, 'live@x', 984012, 'live@x', false),
                (24, '', NULL, 984012, 'live@x', 984012, 'live@x', true),
                (25, '', 'Co-authored-by: Gone <gone@x>', 984012, 'live@x', 984012, 'live@x', true),
                (26, 'Headline', NULL, 984012, 'live@x', 984012, 'live@x', true),
                (27, '', NULL, 984012, NULL, 984012, NULL, true),
                (28, '', 'Body', NULL, NULL, 984012, 'live@x', true),
                (29, '', NULL, NULL, 'live@x', 984012, 'live@x', true),
                (30, 'Headline', 'Body', NULL, NULL, 984012, 'live@x', true),
                (31, 'Headline', 'Body', 984012, 'live@x', NULL, NULL, false),
                (32, 'Headline', 'Body', NULL, 'Gone@x', 984011, 'gone@x', true),
                (33, 'Headline', 'Body', 984011, 'gone@x', NULL, 'Gone@x', true),
                (34, 'Headline', 'Body', 984012, 'gone@x', 984011, 'gone@x', true),
                (35, 'Headline', 'Body', NULL, 'gone@x', NULL, 'gone@x', true),
                (36, 'Headline', 'Body', 984014, 'running@x', 984012, 'live@x', true),
                (37, 'Headline', 'Body', 984012, 'live@x', NULL, 'other@x', true),
                (38, 'Headline', 'Body', NULL, 'other@x', 984012, 'live@x', true),
                (39, 'Headline', 'Body', 984012, 'gone@x', NULL, 'gone@x', true),
                (40, 'Headline', 'Body', NULL, 'gone@x', 984012, 'gone@x', true)
            ) AS kind(n, message, body, author, author_email, committer, committer_email, captured);
            INSERT INTO commit_contributor(commit_id, user_id, role, name, email, ordinal)
            VALUES (984101, NULL, 'AUTHOR', 'Gone', 'gone@x', 0), (984102, NULL, 'COMMITTER', 'Gone', 'gone@x', 0),
                   (984130, 984011, 'AUTHOR', 'Gone', 'gone@x', 0), (984131, 984011, 'COMMITTER', 'Gone', 'gone@x', 0),
                   (984106, 984011, 'CO_AUTHOR', 'Gone', 'gone@x', 1),
                   (984106, 984012, 'AUTHOR', 'Live', 'live@x', 0), (984109, 984011, 'AUTHOR', 'Gone', 'gone@x', 0),
                   (984105, 984011, 'COMMITTER', 'Gone', 'gone@x', 0),
                   (984114, NULL, 'AUTHOR', 'Nobody', 'nobody@x', 0),
                   (984115, 984011, 'AUTHOR', 'Gone', 'gone@x', 0), (984115, 984012, 'AUTHOR', 'Live', 'live@x', 1),
                   (984116, 984011, 'AUTHOR', 'Gone', 'gone@x', 0), (984117, 984011, 'COMMITTER', 'Gone', 'gone@x', 0),
                   (984118, 984011, 'COMMITTER', 'Gone', 'gone@x', 0),
                   (984118, 984012, 'COMMITTER', 'Live', 'live@x', 1), (984104, 984012, 'AUTHOR', 'Live', 'live@x', 0),
                   (984119, 984011, 'AUTHOR', 'Gone', 'gone@x', 0), (984120, 984011, 'COMMITTER', 'Gone', 'gone@x', 0),
                   (984132, NULL, 'AUTHOR', 'Gone', 'gone@x', 0), (984133, NULL, 'COMMITTER', 'Gone', 'gone@x', 0),
                   (984135, 984011, 'COMMITTER', 'Gone', 'gone@x', 0),
                   (984137, 984011, 'COMMITTER', 'Gone', 'gone@x', 0), (984138, 984011, 'AUTHOR', 'Gone', 'gone@x', 0),
                   (984139, 984011, 'COMMITTER', 'Gone', 'gone@x', 0), (984140, 984011, 'AUTHOR', 'Gone', 'gone@x', 0),
                   (984104, NULL, 'CO_AUTHOR', 'Nobody', 'nobody@x', 1),
                   (984105, NULL, 'CO_AUTHOR', 'Nobody', 'nobody@x', 1);
            UPDATE git_commit SET signature_signer_login =
                CASE WHEN id IN (984105, 984119, 984137, 984138) THEN 'Live'
                    WHEN id = 984106 THEN 'other' ELSE 'erased-before' END
            WHERE id IN (984105, 984106, 984115, 984119, 984120, 984137, 984138);
            INSERT INTO commit_file_change(commit_id, filename, change_type, additions, deletions, changes)
            SELECT id, 'file-' || id - 984100, 'MODIFIED', 1, 0, 1 FROM git_commit
            WHERE id BETWEEN 984101 AND 984140 AND id NOT BETWEEN 984122 AND 984126;
            INSERT INTO person_data_request(id, state, counts_json, completed_json, created_at, expires_at, version)
            VALUES ('00000000-0000-0000-0000-000000984013', 'FAILED', '{}', '{}', now(), now() + interval '2 days', 0),
                   ('00000000-0000-0000-0000-000000984014', 'ERASING', '{}', '{}', now(), now() + interval '2 days', 0);
            INSERT INTO identity_restriction(id, provider_id, provider_user_key, provider_team_id, kind,
                                             active_request_id)
            VALUES (gen_random_uuid(), 984001, '11', '', 'ERASED', NULL),
                   (gen_random_uuid(), 984001, '13', '', 'ERASED', '00000000-0000-0000-0000-000000984013'),
                   (gen_random_uuid(), 984001, '14', '', 'ERASED', '00000000-0000-0000-0000-000000984014')
            """);

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(owner, COMMITS))
                    .containsExactly(
                            "1 [] - - live live@x text author",
                            "2 [Headline] Body live live@x - committer",
                            // The author wrote no message. The file list shows that no erasure emptied the commit.
                            "3 [] - live live@x live live@x",
                            "4 [] - - live live@x text author",
                            // The mark clears the signer, also when a living person signed.
                            "5 [Headline] Body live live@x - committer",
                            // The erased person is only a co-author, so the signer stays.
                            "6 [] - live live@x live live@x signer=other text",
                            // The request that stopped erases its own author, also beside an erased committer.
                            "7 [Headline] Body stopped stopped@x live live@x",
                            "8 [Headline] Body stopped stopped@x - committer",
                            "9 [] - - live live@x text author",
                            // A message, no capture, a file list, or an email each says that no erasure emptied the
                            // row.
                            "11 [Headline] - - live@x",
                            "12 [Headline] Body live live@x -",
                            "13 [] Body live@x live@x",
                            "14 [Headline] Body nobody@x nobody@x",
                            // Only the record of a contributor names the erased author. The commit names somebody else.
                            "15 [] - live live@x live live@x text",
                            "16 [] - other@x other@x text",
                            // Only the record of a contributor links the erased committer. In 18, the commit names
                            // somebody else.
                            "17 [Headline] Body live live@x - committer",
                            "18 [Headline] Body live live@x live live@x",
                            // As in 15 and 18, but the commit holds the erased person's email beside the other link.
                            "19 [] - live - live live@x signer=Live text",
                            "20 [Headline] Body live live@x live -",
                            // The erased author wrote no message.
                            "21 [] - - live live@x text author",
                            // The commit counts a changed file, and only an erasure removes the list of a captured
                            // commit.
                            "22 [] - live live@x live live@x text",
                            // No capture ever read the files of 23, and 24 changed none, so nothing proves an erasure.
                            "23 [] - live live@x live live@x",
                            "24 [] - live live@x live live@x",
                            // An earlier release wrote the body back after the erasure of the co-author.
                            "25 [] - live live@x live live@x text",
                            // The message stays: a missing file list alone is no proof.
                            "26 [Headline] - live live@x live live@x",
                            // An empty message with a link, a body or an email is not recognized as an erased author.
                            "27 [] - live - live -",
                            "28 [] Body - live live@x",
                            "29 [] - live@x live live@x",
                            // Only the record of a contributor names the erased person in an empty role.
                            "30 [] - - live live@x text author",
                            "31 [Headline] Body live live@x - committer",
                            // The other role holds the erased person's email without a link, so it goes too. In 34, a
                            // living person is linked there.
                            "32 [] - - - text author committer",
                            "33 [] - - - text author committer",
                            "34 [Headline] Body live gone@x - committer",
                            "35 [] - - - text author committer",
                            // The request that still runs erases its own author.
                            "36 [Headline] Body running running@x live live@x",
                            // The commit holds the email of somebody else without a link in the role of the record. The
                            // living person in the other role signed.
                            "37 [Headline] Body live live@x other@x signer=Live",
                            "38 [] - other@x live live@x signer=Live text",
                            // The record names one role. A living person is linked to the other one and keeps
                            // the email.
                            "39 [Headline] Body live gone@x - committer",
                            "40 [] - - live gone@x text author");
            assertThat(PracticeMigrationFixture.column(
                            owner,
                            "SELECT commit_id - 984100 || ' ' || role || ' ' || email FROM commit_contributor"
                                    + " WHERE commit_id BETWEEN 984101 AND 984140 ORDER BY 1"))
                    .containsExactly(
                            "14 AUTHOR nobody@x",
                            "15 AUTHOR live@x",
                            "18 COMMITTER live@x",
                            // The person behind this record was never erased, so it stays beside the mark.
                            "4 AUTHOR live@x",
                            // A mark of the author or the committer does not take a co-author without a link.
                            "4 CO_AUTHOR nobody@x",
                            "5 CO_AUTHOR nobody@x",
                            "6 AUTHOR live@x");
            // Only 4, 6, 9, 15, 16, 19, 21, 30, 33, 38 and 40 name a person whose erasure is complete as author or
            // co-author. The list stays when a commit only looks emptied (1), has no message (3), or names the person
            // as committer (5, 17, 18, 20, 31, 34, 37, 39), and while the erasure of its author has not finished (7, 8,
            // 36). It also stays when only the email of an erased committer shows that they are the author (32, 35).
            assertThat(PracticeMigrationFixture.column(owner, """
                            SELECT commit_id - 984100 || ' ' || filename FROM commit_file_change
                            WHERE commit_id BETWEEN 984101 AND 984140 ORDER BY commit_id
                            """))
                    .containsExactly(
                            "1 file-1",
                            "2 file-2",
                            "3 file-3",
                            "5 file-5",
                            "7 file-7",
                            "8 file-8",
                            "11 file-11",
                            "12 file-12",
                            "13 file-13",
                            "14 file-14",
                            "17 file-17",
                            "18 file-18",
                            "20 file-20",
                            "27 file-27",
                            "28 file-28",
                            "29 file-29",
                            "31 file-31",
                            "32 file-32",
                            "34 file-34",
                            "35 file-35",
                            "36 file-36",
                            "37 file-37",
                            "39 file-39");
            assertThat(PracticeMigrationFixture.column(
                            owner,
                            "SELECT tgenabled::text FROM pg_trigger WHERE tgname = 'trg_git_commit_drops_erased_rows'"))
                    .containsExactly("A");
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining("restore the verified pre-upgrade database backup");
        }
    }

    @Test
    void shouldKeepTheEmptyPartsOfAnEarlierCommitEmptyAndLetANewOneTakeThem() throws Exception {
        String changelog = "-fix-commits-without-a-message.xml";
        TestDatabase owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, "prod", changelog);
        PracticeMigrationFixture.execute(owner, """
            INSERT INTO identity_provider(id, type, server_url)
            VALUES (984001, 'GITHUB', 'https://github.no-message.example.test'),
                   (984002, 'GITLAB', 'https://gitlab.no-message.example.test');
            INSERT INTO repository(id, native_id, provider_id, name, name_with_owner, is_archived, is_disabled,
                                   is_private, visibility)
            VALUES (984001, 1, 984001, 'repo', 'course/repo', false, false, false, 'PUBLIC'),
                   (984002, 1, 984002, 'repo', 'course/repo', false, false, false, 'PRIVATE');
            INSERT INTO git_commit(id, repository_id, sha, message, message_body, author_email, committer_email,
                                   git_details_captured_at, created_at, authored_at, committed_at, additions, deletions,
                                   changed_files)
            SELECT 984100 + n, 984001, lpad(n::text, 40, '0'), message, body, 'live@x', committer,
                   CASE WHEN captured THEN now() END, now() - age, now(), now(), 0, 0, 0
            FROM (VALUES
                (1, '', NULL, false, interval '2 days', 'live@x'),
                (2, '', NULL, true, interval '2 days', 'live@x'),
                (3, '', NULL, false, NULL, 'live@x'),
                (4, '', NULL, false, interval '2 days', 'live@x'),
                (5, '', 'Body', false, interval '2 days', 'live@x'),
                (6, 'Headline', NULL, false, interval '2 days', 'live@x'),
                (7, '', NULL, false, interval '-1 minute', NULL),
                (8, 'Headline', NULL, false, interval '2 days', NULL),
                (9, 'Headline', NULL, false, interval '2 days', NULL)
            ) AS kind(n, message, body, captured, age, committer);
            INSERT INTO commit_file_change(commit_id, filename, change_type, additions, deletions, changes)
            VALUES (984104, 'file', 'MODIFIED', 1, 0, 1);
            INSERT INTO commit_contributor(commit_id, role, name, email, ordinal)
            VALUES (984109, 'COMMITTER', 'Live', 'live@x', 0);
            INSERT INTO git_commit(id, repository_id, sha, message, author_email, parent_count, created_at,
                                   authored_at, committed_at, additions, deletions, changed_files)
            SELECT 984100 + n, 984002, lpad(n::text, 40, '0'), 'Headline', author, parents, now() - interval '2 days',
                   now(), now(), 0, 0, 0
            FROM (VALUES (10, 'live@x', NULL), (11, 'live@x', 1), (12, NULL, NULL)) AS kind(n, author, parents)
            """);

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = liquibase(connection)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", changelog);

            // A file list, a body or a message each says that no erasure emptied the commit. 7 came after the marks:
            // its message and committer can still be on their way.
            assertThat(PracticeMigrationFixture.column(
                            owner, "SELECT id - 984100 FROM git_commit WHERE authored_text_erased ORDER BY id"))
                    .containsExactly("1", "2", "3");
            // The record of a contributor names the committer of 9. A GitLab push stored 10 without its committer,
            // which a
            // sync adds. A sync stored 11, and 12 lost its author too.
            assertThat(PracticeMigrationFixture.column(
                            owner, "SELECT id - 984100 FROM git_commit WHERE committer_erased ORDER BY id"))
                    .containsExactly("8", "11", "12");
            PracticeMigrationFixture.execute(
                    owner,
                    "UPDATE git_commit SET message = 'Again', message_body = 'Again', committer_email = 'again@x'"
                            + " WHERE id IN (984101, 984107, 984108)");
            assertThat(PracticeMigrationFixture.column(
                            owner,
                            "SELECT concat_ws(' ', id - 984100, message, message_body, committer_email) FROM git_commit"
                                    + " WHERE id IN (984101, 984107, 984108) ORDER BY id"))
                    .containsExactly("1  again@x", "7 Again Again again@x", "8 Again Again");
            // The author of 10 is its committer too.
            PracticeMigrationFixture.execute(
                    owner, "UPDATE git_commit SET committer_email = 'live@x' WHERE id = 984110");
            assertThat(PracticeMigrationFixture.column(
                            owner,
                            "SELECT concat_ws(' ', message, author_email, committer_email) FROM git_commit"
                                    + " WHERE id = 984110"))
                    .containsExactly("Headline live@x live@x");
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", changelog))
                    .hasStackTraceContaining("restore the verified pre-upgrade database backup");
        }
    }

    private static TestDatabase database() {
        String name = "earlier_erased_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return PostgreSQLTestContainer.asOwner(database);
    }

    private static Liquibase liquibase(Connection connection) throws Exception {
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }

    private static String file(String name) throws Exception {
        try (var input = Objects.requireNonNull(
                EarlierErasedCommitsMigrationTest.class.getResourceAsStream("/db/cutover-seeds/" + name))) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
