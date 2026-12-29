package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The upgrade removes the revisions of the reviews and no review. The rollback gives every review a revision again. */
@Tag("database")
class ReviewsReadAgainMigrationTest {
    private static final String CHANGELOG = "-refactor-reviews-read-again.xml";
    private static final String CONTEXT = "prod";
    private static final String REVIEWS = """
            SELECT to_jsonb(r)::text FROM review r UNION ALL SELECT to_jsonb(p)::text FROM review_practice p
            UNION ALL SELECT to_jsonb(i)::text FROM review_item i ORDER BY 1""";
    /** Every table, index, constraint, policy, function and trigger of the revisions, with its definition. */
    private static final String OBJECTS = """
            SELECT 'class ' || relname || ' ' || relrowsecurity FROM pg_class WHERE relname LIKE '%review\\_progress%'
            UNION ALL SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname LIKE '%review\\_progress%'
            UNION ALL SELECT concat_ws(' ', policyname, roles, qual, with_check) FROM pg_policies
              WHERE tablename LIKE '%review\\_progress%'
            UNION ALL SELECT pg_get_functiondef(oid) FROM pg_proc
              WHERE prokind = 'f' AND (proname LIKE '%review\\_progress%' OR prosrc LIKE '%review\\_progress%')
            UNION ALL SELECT pg_get_triggerdef(oid) FROM pg_trigger
              WHERE NOT tgisinternal AND tgname LIKE '%review\\_progress%'
            ORDER BY 1""";

    private static final String WITHOUT_REVISION =
            "SELECT id::text FROM review r WHERE NOT EXISTS (SELECT 1 FROM review_progress p WHERE p.review_id = r.id"
                    + " AND p.workspace_id = r.workspace_id)";

    @Test
    void shouldKeepEveryReviewInTheUpgradeAndGiveEachARevisionInTheRollback() throws Exception {
        var database = PracticeMigrationFixture.historyBefore(CONTEXT, CHANGELOG);
        assertThat(PracticeMigrationFixture.column(database, WITHOUT_REVISION)).isEmpty();
        assertThat(PracticeMigrationFixture.column(database, "SELECT review_id::text FROM review_progress"))
                .isNotEmpty();
        var reviews = PracticeMigrationFixture.column(database, REVIEWS);
        var objects = PracticeMigrationFixture.column(database, OBJECTS);
        // The table, its key, two constraints, one policy, six functions and eight triggers.
        assertThat(objects).hasSizeGreaterThanOrEqualTo(19);

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, CONTEXT, CHANGELOG);

            assertThat(PracticeMigrationFixture.column(database, OBJECTS)).isEmpty();
            assertThat(PracticeMigrationFixture.column(database, REVIEWS)).isEqualTo(reviews);
            // A trigger that was left behind would refuse each of these writes.
            PracticeMigrationFixture.execute(database, """
                    UPDATE review SET id = id;
                    UPDATE review_practice SET review_id = review_id;
                    UPDATE review_item SET review_id = review_id;""");

            PracticeMigrationFixture.rollbackOnly(liquibase, CONTEXT, CHANGELOG);

            assertThat(PracticeMigrationFixture.column(database, OBJECTS)).isEqualTo(objects);
            assertThat(PracticeMigrationFixture.column(database, REVIEWS)).isEqualTo(reviews);
            assertThat(PracticeMigrationFixture.column(database, WITHOUT_REVISION))
                    .isEmpty();
        }
    }
}
