package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.sql.DriverManager;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** An outranked result takes no place in the unique key of a review's results. */
@Tag("database")
class ResultReviewClaimMigrationTest {
    private static final String CHANGELOG = "-fix-outranked-results.xml";
    private static final String INDEX = "uk_result_review_claim";
    private static final String FIRST = "00000000-0000-0000-0000-000000978021";
    private static final String SECOND = "00000000-0000-0000-0000-000000978022";
    private static final String ROWS = "SELECT to_jsonb(r)::text FROM result r ORDER BY id";

    @Test
    void shouldKeepEveryResultAndFreeOnlyThePlaceOfAnOutrankedOne() throws Exception {
        var database = PracticeMigrationFixture.historyBefore("prod", CHANGELOG);
        NativePracticeFixture.seedResultParent(database);
        insert(database, FIRST);
        end(database, FIRST, "OUTRANKED");
        assertThatThrownBy(() -> insert(database, SECOND)).hasStackTraceContaining(INDEX);
        var before = PracticeMigrationFixture.column(database, ROWS);
        assertThat(before).hasSizeGreaterThan(1);

        try (var liquibase = liquibase(database)) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(PracticeMigrationFixture.column(database, ROWS)).isEqualTo(before);
        end(database, FIRST, "REPLACED");
        assertThatThrownBy(() -> insert(database, SECOND)).hasStackTraceContaining(INDEX);
        end(database, FIRST, "OUTRANKED");
        insert(database, SECOND);

        // The old key has one place for the two results, so the rollback stops and keeps the new index.
        try (var liquibase = liquibase(database)) {
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining(INDEX);
        }
        assertThat(definition(database)).contains("OUTRANKED");

        PracticeMigrationFixture.execute(database, "DELETE FROM result WHERE id='" + SECOND + "'");
        try (var liquibase = liquibase(database)) {
            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
        }
        assertThat(definition(database)).doesNotContain("OUTRANKED");
        assertThatThrownBy(() -> insert(database, SECOND)).hasStackTraceContaining(INDEX);
    }

    private static void insert(TestDatabase database, String id) {
        PracticeMigrationFixture.execute(
                database, NativePracticeFixture.insertResult("MET", "'{}'").replace(FIRST, id));
    }

    private static void end(TestDatabase database, String id, String reason) {
        PracticeMigrationFixture.execute(
                database, "UPDATE result SET ended_at=recorded_at,end_reason='" + reason + "' WHERE id='" + id + "'");
    }

    private static String definition(TestDatabase database) {
        return String.valueOf(PracticeMigrationFixture.column(
                        database, "SELECT indexdef FROM pg_indexes WHERE indexname='" + INDEX + "'")
                .getFirst());
    }

    private static Liquibase liquibase(TestDatabase database) throws Exception {
        var connection = DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
        return new Liquibase(
                "db/master.xml",
                new ClassLoaderResourceAccessor(),
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection)));
    }
}
