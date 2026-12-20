package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Each practice of a review from before the stored level gets the level that the server read from the kind of review:
 * a scan reviews each listed file, and any other review the item itself (ADR 0167 decision 5). From then on, every
 * practice of a review names one of the two levels.
 */
@Tag("database")
class ReviewPracticeLevelMigrationTest {
    private static final String CHANGELOG = "-feat-review-practice-level.xml";
    private static final String ITEM_REVIEW = "00000000-0000-0000-0000-000000978011";
    private static final String SCAN = "00000000-0000-0000-0000-000000978111";

    @Test
    void shouldGiveEachOlderPracticeTheLevelOfItsReviewKindAndRequireALevel() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "review_practice_level_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        NativePracticeFixture.seedResultParent(database);
        PracticeMigrationFixture.execute(database, """
            INSERT INTO item(id, workspace_id, kind, source_id) VALUES (978110, 978001, 'scm.repository', 4210);
            INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, status, ordered_at, budget_usd,
                               version_kind, audience)
            VALUES ('%s', 978001, 978110, 'SCAN', 'head', 'REQUEST', 'QUEUED', now(), 1,
                    'REPOSITORY_COMMIT', 'OPERATIONAL');
            INSERT INTO review_practice(review_id, workspace_id, practice_id, practice_version_id, status)
            VALUES ('%s', 978001, 978004, 978005, 'READY');
            """.formatted(SCAN, SCAN));

        liquibase(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));
        assertLevels(database);

        // As after a run that stopped before Liquibase recorded the backfill: it runs again and changes nothing.
        PracticeMigrationFixture.execute(
                database, "DELETE FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG + "' AND id LIKE '%-2'");
        liquibase(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));
        assertLevels(database);

        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, """
            INSERT INTO review_practice(review_id, workspace_id, practice_id, practice_version_id, status)
            VALUES ('%s', 978001, 978004, 978005, 'READY')\
            """.formatted(SCAN)))
                .as("a practice without a level")
                .hasMessageContaining("level");
        PracticeMigrationFixture.execute(database, "DELETE FROM review_practice WHERE review_id = '" + SCAN + "'");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, """
            INSERT INTO review_practice(review_id, workspace_id, practice_id, practice_version_id, status,
                                        level)
            VALUES ('%s', 978001, 978004, 978005, 'READY', 'FILE')\
            """.formatted(SCAN)))
                .as("a level that is neither the item nor its members")
                .hasMessageContaining("ck_review_practice_level");

        // An item-level practice of a scan reviews the repository at the commit, and never one of its files.
        PracticeMigrationFixture.execute(database, """
            INSERT INTO review_practice(review_id, workspace_id, practice_id, practice_version_id, status, level)
            VALUES ('%1$s', 978001, 978004, 978005, 'READY', 'ITEM');
            INSERT INTO review_item(review_id, workspace_id, practice_id, item_id, item_version)
            VALUES ('%1$s', 978001, 978004, 978110, 'head');
            INSERT INTO item(id, workspace_id, kind, parent_id, path)
            VALUES (978112, 978001, 'scm.file', 978110, 'a.ts');
            """.formatted(SCAN));
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT item_id::text FROM review_item WHERE review_id = '" + SCAN + "'"))
                .containsExactly("978110");
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, """
            INSERT INTO review_item(review_id, workspace_id, practice_id, item_id, item_version)
            VALUES ('%s', 978001, 978004, 978112, 'file-a')\
            """.formatted(SCAN)))
                .as("a file of the repository for an item-level practice")
                .hasMessageContaining("outside review scope");
        PracticeMigrationFixture.execute(database, """
            INSERT INTO result(id, workspace_id, review_id, practice_id, practice_version_id, item_id, item_version,
                               outcome, summary, coverage, recorded_at)
            VALUES ('00000000-0000-0000-0000-000000978121', 978001, '%s', 978004, 978005, 978110, 'head', 'MET',
                    'The repository runs its tests', '{}', now())\
            """.formatted(SCAN));
        assertThat(PracticeMigrationFixture.column(
                        database, "SELECT item_id::text FROM result WHERE review_id = '" + SCAN + "'"))
                .as("an item-level practice of a scan judges the repository at the commit")
                .containsExactly("978110");

        liquibase(database, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG));
        for (String function : List.of("check_review_item_scope", "guard_result_insert"))
            assertThat(PracticeMigrationFixture.column(
                            database, "SELECT pg_get_functiondef('public." + function + "'::regproc)"))
                    .as("the rollback restores the scope rule by the kind of review in %s", function)
                    .singleElement()
                    .asString()
                    .contains("v.kind='SCAN' AND NOT EXISTS")
                    .doesNotContain("level");
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT column_name FROM information_schema.columns WHERE table_schema = 'public'"
                                + " AND table_name = 'review_practice' AND column_name = 'level'"))
                .isEmpty();
    }

    private static void assertLevels(TestDatabase database) {
        assertThat(level(database, ITEM_REVIEW))
                .as("a practice of an item review")
                .containsExactly("ITEM");
        assertThat(level(database, SCAN)).as("a practice of a scan").containsExactly("MEMBER");
    }

    private static List<@Nullable String> level(TestDatabase database, String review) {
        return PracticeMigrationFixture.column(
                database, "SELECT level FROM review_practice WHERE review_id = '" + review + "'");
    }

    private interface Migration {
        void run(Liquibase liquibase) throws Exception;
    }

    private static void liquibase(TestDatabase database, Migration migration) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            migration.run(liquibase);
        }
    }
}
