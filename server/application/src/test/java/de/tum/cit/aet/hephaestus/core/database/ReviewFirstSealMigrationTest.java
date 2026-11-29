package de.tum.cit.aet.hephaestus.core.database;

import static org.assertj.core.api.Assertions.assertThat;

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

/** Each review of the previous release gets its first seal from its earliest result, or from its close. */
@Tag("database")
class ReviewFirstSealMigrationTest {
    private static final String CHANGELOG = "-feat-review-sealed-at-guard.xml";
    private static final String SEALED = "00000000-0000-0000-0000-000000978011";
    private static final String CLOSED = "00000000-0000-0000-0000-000000978091";
    private static final String OPEN = "00000000-0000-0000-0000-000000978092";

    @Test
    void shouldSealEachReviewAtItsFirstResultOrItsCloseAndChangeNothingWhenRunAgain() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "review_first_seal_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        NativePracticeFixture.seedResultParent(database);
        PracticeMigrationFixture.execute(database, """
                %s;
                UPDATE review SET status = 'COMPLETE', completed_at = '2026-10-03T08:00:00Z' WHERE id = '%s';
                INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, status, ordered_at, completed_at)
                VALUES ('%s', 978001, 978006, 'ITEM', 'native-v2', 'REQUEST', 'COMPLETE', now(), '2026-10-05T08:00:00Z'),
                       ('%s', 978001, 978006, 'ITEM', 'native-v3', 'REQUEST', 'QUEUED', now(), NULL);
                """.formatted(
                        NativePracticeFixture.insertResult("MET", "'{}'", "'2026-10-01T08:00:00Z'"),
                        SEALED,
                        CLOSED,
                        OPEN));

        liquibase(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));
        assertSeals(database);

        // As after a run that stopped before Liquibase recorded the backfill: it runs again and changes nothing.
        PracticeMigrationFixture.execute(
                database,
                "DELETE FROM databasechangelog WHERE filename LIKE '%" + CHANGELOG + "' AND id LIKE '%-3'");
        liquibase(database, liquibase -> PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG));
        assertSeals(database);

        liquibase(database, liquibase -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG));
        assertThat(PracticeMigrationFixture.column(
                        database,
                        "SELECT count(*) FROM information_schema.columns WHERE table_name = 'review'"
                                + " AND column_name = 'sealed_at'"))
                .containsExactly("0");
    }

    private static void assertSeals(TestDatabase database) {
        assertThat(seal(database, SEALED)).as("the earliest result").containsExactly("2026-10-01 08:00:00+00");
        assertThat(seal(database, CLOSED)).as("closed with no result").containsExactly("2026-10-05 08:00:00+00");
        assertThat(seal(database, OPEN)).as("open with no result").containsExactly((String) null);
    }

    private static List<@Nullable String> seal(TestDatabase database, String review) {
        return PracticeMigrationFixture.column(
                database, "SELECT (sealed_at AT TIME ZONE 'UTC')::text || '+00' FROM review WHERE id = '" + review + "'");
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
