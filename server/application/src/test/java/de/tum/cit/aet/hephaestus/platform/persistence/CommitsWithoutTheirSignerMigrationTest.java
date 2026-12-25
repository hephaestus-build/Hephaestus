package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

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

/** The column of the signer goes, and the trigger that named it still keeps erased people off their commits. */
@Tag("database")
class CommitsWithoutTheirSignerMigrationTest {
    private static final String CHANGELOG = "-refactor-commits-without-their-signer.xml";

    private static final String COLUMN = "SELECT column_name FROM information_schema.columns"
            + " WHERE table_name = 'git_commit' AND column_name = 'signature_signer_login'";
    private static final String COMMITS =
            "SELECT concat_ws(' ', id, '[' || message || ']', COALESCE(author_email, '-'), COALESCE(committer_email, '-'))"
                    + " FROM git_commit WHERE id BETWEEN 984301 AND 984304 ORDER BY id";
    private static final String TRIGGER_MODE = "SELECT tgenabled FROM pg_trigger"
            + " WHERE tgname = 'trg_git_commit_keeps_erased' AND tgrelid = 'git_commit'::regclass";

    @Test
    void shouldDropTheSignerAndKeepErasedPeopleOffTheirCommits() throws Exception {
        TestDatabase database = PostgreSQLTestContainer.createDatabase(
                "commit_signer_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO identity_provider(id, type, server_url)
                VALUES (984301, 'GITHUB', 'https://github.commit-signer.example.test');
                INSERT INTO repository(id, native_id, provider_id, name, name_with_owner, is_archived, is_disabled,
                                       is_private, visibility)
                VALUES (984301, 1, 984301, 'repo', 'course/repo', false, false, false, 'PUBLIC');
                INSERT INTO git_commit(id, repository_id, sha, message, author_email, committer_email,
                                       signature_signer_login, authored_at, committed_at, additions, deletions,
                                       changed_files)
                SELECT id, 984301, lpad(id::text, 40, '0'), 'Headline', 'author@x', 'committer@x', 'signer', now(),
                       now(), 0, 0, 0
                FROM generate_series(984301, 984304) id""");

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(database, COLUMN)).isEmpty();
            assertThat(PracticeMigrationFixture.column(database, TRIGGER_MODE)).containsExactly("A");
            markAndWriteBack(database, 984301, "author_erased");
            markAndWriteBack(database, 984302, "committer_erased");
            assertThat(PracticeMigrationFixture.column(database, COMMITS))
                    .containsExactly(
                            "984301 [] - new-committer@x",
                            "984302 [back] new-author@x -",
                            "984303 [Headline] author@x committer@x",
                            "984304 [Headline] author@x committer@x");

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(database, COLUMN)).hasSize(1);
            assertThat(PracticeMigrationFixture.column(database, TRIGGER_MODE)).containsExactly("A");
            PracticeMigrationFixture.execute(
                    database, "UPDATE git_commit SET signature_signer_login = 'signer' WHERE id IN (984303, 984304)");
            markAndWriteBack(database, 984303, "author_erased");
            assertThat(PracticeMigrationFixture.column(database, COMMITS))
                    .contains("984303 [] - new-committer@x", "984304 [Headline] author@x committer@x");
            assertThat(PracticeMigrationFixture.column(
                            database, "SELECT id::text FROM git_commit WHERE signature_signer_login IS NOT NULL"))
                    .as("the function of the previous release clears the signer again")
                    .containsExactly("984304");
        }
    }

    /** An erasure sets the mark, and a later sync writes the commit again. */
    private static void markAndWriteBack(TestDatabase database, long commit, String mark) {
        PracticeMigrationFixture.execute(database, "UPDATE git_commit SET " + mark + " = true WHERE id = " + commit);
        PracticeMigrationFixture.execute(
                database,
                "UPDATE git_commit SET message = 'back', author_email = 'new-author@x', committer_email = 'new-committer@x'"
                        + " WHERE id = " + commit);
    }
}
