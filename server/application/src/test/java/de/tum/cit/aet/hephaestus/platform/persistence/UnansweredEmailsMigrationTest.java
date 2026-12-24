package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** An unanswered email goes back to the queue once. Every other row of the queue stays as it is. */
@Tag("database")
class UnansweredEmailsMigrationTest {
    private static final String CHANGELOG = "-fix-ask-again-unanswered-emails.xml";

    private static final String QUEUE = """
        SELECT CASE repository_id WHEN 983001 THEN 'GITHUB' ELSE 'GITLAB' END || ' ' || state || ' ' || attempts || ' '
            || CASE WHEN finished_at IS NULL THEN 'open' ELSE 'finished' END
        FROM commit_identity_resolution WHERE id BETWEEN 983101 AND 983108 ORDER BY id
        """;

    @Test
    void shouldAskAgainOnlyForTheEmailsThatEndedUnanswered() throws Exception {
        String name = "unanswered_emails_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
            INSERT INTO identity_provider(id, type, server_url)
            VALUES (983001, 'GITHUB', 'https://github.unanswered.example.test'),
                   (983002, 'GITLAB', 'https://gitlab.unanswered.example.test');
            INSERT INTO repository(id, native_id, provider_id, name, name_with_owner, is_archived, is_disabled,
                                   is_private, visibility)
            SELECT id, id, id, 'repo', 'course/repo-' || id, false, false, false, 'PUBLIC'
            FROM generate_series(983001, 983002) AS id;
            INSERT INTO git_commit(id, repository_id, sha, message, author_email, authored_at, committed_at,
                                   additions, deletions, changed_files)
            SELECT id, id, repeat('a', 40), 'message', 'author@example.test', now(), now(), 0, 0, 0
            FROM generate_series(983001, 983002) AS id;
            INSERT INTO commit_identity_resolution(id, repository_id, commit_id, source, state, attempts, finished_at)
            SELECT 983100 + 4 * (repository - 983001) + position, repository, repository, 'AUTHOR', state, attempts,
                CASE WHEN state <> 'PENDING' THEN timestamptz '2026-11-25 21:05Z' END
            FROM generate_series(983001, 983002) AS repository,
                (VALUES (1, 'PENDING', 3), (2, 'RESOLVED', 1), (3, 'NO_ACCOUNT', 2), (4, 'UNANSWERED', 5))
                    AS stored(position, state, attempts)
            """);

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(PracticeMigrationFixture.column(owner, QUEUE))
                    .containsExactly(
                            "GITHUB PENDING 3 open",
                            "GITHUB RESOLVED 1 finished",
                            "GITHUB NO_ACCOUNT 2 finished",
                            "GITHUB PENDING 0 open",
                            "GITLAB PENDING 3 open",
                            "GITLAB RESOLVED 1 finished",
                            "GITLAB NO_ACCOUNT 2 finished",
                            "GITLAB PENDING 0 open");
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining("Restore the backup taken before this upgrade");
        }
    }
}
