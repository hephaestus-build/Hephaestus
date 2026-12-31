package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.UUID;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The facts of a provider and the settings of the removed public activity pages that no code reads leave the database. */
@Tag("database")
class UnreadColumnsMigrationTest {
    private static final String CHANGE_SET = "1798560698824-42";

    private static final String ROWS = """
            SELECT 'milestone ' || title || ' ' || native_id FROM milestone WHERE id = 991001
            UNION ALL SELECT 'comment ' || body FROM issue_comment WHERE id = 991001
            UNION ALL SELECT 'member ' || role FROM membership WHERE workspace_id = 991001
            UNION ALL SELECT 'workspace ' || slug FROM workspace WHERE id = 991001 ORDER BY 1""";
    private static final String REPOSITORY = """
            SELECT name_with_owner || ' ' || visibility || ' ' || default_branch FROM repository
            WHERE provider_id = 991001 AND native_id = 77""";

    @Test
    void shouldKeepEachRowAndStoreRepositoriesOverTheUpgradeAndBack() throws Exception {
        var name = "unread_columns_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        var contexts = new Contexts("prod");
        var labels = new LabelExpression();
        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var schema = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            var before = liquibase.listUnrunChangeSets(contexts, labels).stream()
                    .takeWhile(change -> !change.getId().equals(CHANGE_SET))
                    .count();
            liquibase.update((int) before, contexts, labels);
            seed(owner);
            var fingerprint = SchemaFingerprint.of(schema);
            var rows = PracticeMigrationFixture.column(owner, ROWS);
            assertThat(rows).hasSize(4);

            liquibase.update(1, contexts, labels);

            assertThat(PracticeMigrationFixture.column(owner, ROWS)).isEqualTo(rows);
            storeRepository(owner, "lab/first", "now() - interval '2 minutes'");
            storeRepository(owner, "lab/renamed", "now() - interval '1 minute'");
            assertThat(PracticeMigrationFixture.column(owner, REPOSITORY)).containsExactly("lab/renamed PRIVATE trunk");

            liquibase.rollback(1, contexts, labels);

            assertThat(SchemaFingerprint.difference(fingerprint, SchemaFingerprint.of(schema)))
                    .isEmpty();
            assertThat(PracticeMigrationFixture.column(owner, ROWS)).isEqualTo(rows);
            storeRepository(owner, "lab/back", "now()");
            assertThat(PracticeMigrationFixture.column(owner, REPOSITORY)).containsExactly("lab/back PRIVATE trunk");
        }
    }

    private static void seed(TestDatabase database) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO workspace (id, slug, display_name, account_login, account_type, status, public_activity_enabled)
                VALUES (991001, 'unread', 'Unread', 'lab', 'ORG', 'ACTIVE', TRUE);
                INSERT INTO account (id, display_name) VALUES (991001, 'Member');
                INSERT INTO membership (workspace_id, account_id, role, public_activity_seen)
                VALUES (991001, 991001, 'MEMBER', TRUE);
                INSERT INTO identity_provider (id, type, server_url) VALUES (991001, 'GITLAB', 'https://unread.example.test');
                INSERT INTO milestone (id, native_id, provider_id, number, title, closed_issues_count, open_issues_count)
                OVERRIDING SYSTEM VALUE VALUES (991001, 5, 991001, 1, 'First', 3, 4);
                INSERT INTO issue_comment (id, native_id, provider_id, body, author_association)
                OVERRIDING SYSTEM VALUE VALUES (991001, 6, 991001, 'Kept', 'MEMBER')""");
    }

    /** The first answer inserts the repository, and each later one updates it. */
    private static void storeRepository(TestDatabase database, String path, String observedAt) {
        PracticeMigrationFixture.execute(database, """
                SELECT store_repository_observation(991001, 1, 991001, 77, NULL, NULL, %s, 'PRIVATE', 'PRIVATE',
                    jsonb_build_object('name_with_owner', '%s', 'default_branch', 'trunk'), TRUE, NULL, FALSE)""".formatted(observedAt, path));
    }
}
