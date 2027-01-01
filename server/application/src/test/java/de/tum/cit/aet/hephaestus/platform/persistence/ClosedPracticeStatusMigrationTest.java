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
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A practice of a closed item review ends Done exactly when its run produced a candidate, kept or refused, and
 * Withheld otherwise. The correction sets each older practice the same way from the pairs that still exist.
 */
@Tag("database")
class ClosedPracticeStatusMigrationTest {
    private static final String CHANGELOG = "-fix-closed-practice-status-from-membership.xml";

    @Test
    void shouldSetEachClosedPracticeFromItsPairsAndKeepWhatItCannotRead() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "closed_practice_status_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        NativePracticeFixture.seedResultParent(database);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO review_check(id,workspace_id,review_id,practice_id,practice_version_id,item_id,item_version,person_account_id,outcome,summary,coverage,recorded_at)
                SELECT '00000000-0000-0000-0000-000000978021',workspace_id,id,978004,978005,item_id,item_version,
                       978003,'MET','Review summary','{}',now() FROM review WHERE id='00000000-0000-0000-0000-000000978011'
                """);
        String refused = review(database, 1, "PARTIAL", "RESULT_WITHHELD", "WITHHELD", "quote_unverified");
        pair(database, refused, "WITHHELD", "quote_unverified");
        String failed = review(database, 2, "PARTIAL", "EXECUTION_INCOMPLETE", "DONE", null);
        pair(database, failed, "WITHHELD", "EXECUTION_FAILED");
        String unmeasured = review(database, 3, "PARTIAL", "TIMED_OUT", "DONE", null);
        pair(database, unmeasured, "LISTED", null);
        String erased = review(database, 4, "COMPLETE", null, "DONE", null);
        String captured = review(database, 5, "PARTIAL", "EXECUTION_INCOMPLETE", "WITHHELD", "CONSENT_WITHHELD");
        pair(database, captured, "WITHHELD", "NOT_RUN");
        String running = review(database, 6, "RUNNING", null, "WITHHELD", "quote_unverified");
        pair(database, running, "WITHHELD", "quote_unverified");
        String tried = review(database, 7, "COMPLETE", null, "WITHHELD", "NOT_RUN");
        pair(database, tried, "TRIED", null);
        String replaced = review(database, 8, "CANCELLED", "REPLACED", "DONE", null);
        pair(database, replaced, "LISTED", null);
        String staged = review(database, 9, "COMPLETE", null, "DONE", null);
        pair(database, staged, "STAGED", null);
        String longReason = review(database, 10, "PARTIAL", "EXECUTION_INCOMPLETE", "DONE", null);
        pair(database, longReason, "WITHHELD", "A_LEGACY_REASON_".repeat(4));
        String owed = review(database, 11, "RUNNING", null, "DONE", null);
        pair(database, owed, "LISTED", null);
        // A judged pair names a result of its own review, so the seeded review that recorded the result ends judged.
        String judged = "00000000-0000-0000-0000-000000978011";
        PracticeMigrationFixture.execute(database, """
                UPDATE review SET status='COMPLETE', completed_at=now() WHERE workspace_id=978001 AND id='%1$s';
                UPDATE review_practice SET status='WITHHELD', reason='NOT_RUN'
                WHERE workspace_id=978001 AND review_id='%1$s' AND practice_id=978004;
                UPDATE review_item SET state='JUDGED', check_id='00000000-0000-0000-0000-000000978021'
                WHERE workspace_id=978001 AND review_id='%1$s' AND practice_id=978004 AND item_id=978006;
                """.formatted(judged));

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }

        assertThat(practice(database, refused))
                .as("a run whose candidate admission refused produced one")
                .isEqualTo("DONE/");
        assertThat(practice(database, failed))
                .as("a practice that its run never measured takes its pair's reason")
                .isEqualTo("WITHHELD/EXECUTION_FAILED");
        assertThat(practice(database, unmeasured))
                .as("a pair without a reason leaves the reason of the review's stop")
                .isEqualTo("WITHHELD/NOT_RUN");
        assertThat(practice(database, erased))
                .as("a practice whose pairs an erasure removed has nothing to read from")
                .isEqualTo("DONE/");
        assertThat(practice(database, captured))
                .as("a practice that capture withheld keeps its own reason")
                .isEqualTo("WITHHELD/CONSENT_WITHHELD");
        assertThat(practice(database, running))
                .as("a review that still runs sets its refused candidate's practice Done, because closure skips it")
                .isEqualTo("DONE/");
        assertThat(practice(database, tried))
                .as("a pair that a trial kept produced a candidate")
                .isEqualTo("DONE/");
        assertThat(practice(database, replaced))
                .as("a stop that leaves nothing owed keeps its own reason")
                .isEqualTo("WITHHELD/REPLACED");
        assertThat(practice(database, staged))
                .as("a staged pair produced no candidate, and a complete review leaves it owed")
                .isEqualTo("WITHHELD/NOT_RUN");
        assertThat(practice(database, longReason))
                .as("a pair reason longer than the practice reason column leaves the practice as it is")
                .isEqualTo("DONE/");
        assertThat(practice(database, owed))
                .as("a review that still runs keeps its Done practices")
                .isEqualTo("DONE/");
        assertThat(practice(database, judged))
                .as("a judged pair produced a candidate")
                .isEqualTo("DONE/");
    }

    /** Inserts an item review of the seeded practice and item, with that practice in {@code practiceStatus}. */
    private static String review(
            TestDatabase database,
            int n,
            String status,
            @Nullable String stop,
            String practiceStatus,
            @Nullable String practiceReason) {
        String id = "00000000-0000-0000-0000-0000009782%02d".formatted(n);
        boolean closed = !status.equals("RUNNING");
        PracticeMigrationFixture.execute(database, """
                INSERT INTO review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,version_kind,
                                   audience,completed_at,stop_reason)
                VALUES('%1$s',978001,978006,'ITEM','native-v1','REQUEST','%2$s',now(),'ITEM_REVISION','PERSONAL',
                       %3$s,%4$s);
                INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,reason,level)
                VALUES('%1$s',978001,978004,978005,'%5$s',%6$s,'ITEM');
                """.formatted(
                        id, status, closed ? "now()" : "NULL", literal(stop), practiceStatus, literal(practiceReason)));
        return id;
    }

    private static void pair(TestDatabase database, String review, String state, @Nullable String reason) {
        PracticeMigrationFixture.execute(database, """
                INSERT INTO review_item(review_id,workspace_id,practice_id,item_id,item_version,state,reason)
                VALUES('%s',978001,978004,978006,'native-v1','%s',%s);
                """.formatted(review, state, literal(reason)));
    }

    private static String literal(@Nullable String value) {
        return value == null ? "NULL" : "'" + value + "'";
    }

    /** The practice's status and reason, as status/reason. */
    private static @Nullable String practice(TestDatabase database, String review) {
        return PracticeMigrationFixture.column(
                        database,
                        "SELECT status || '/' || COALESCE(reason, '') FROM review_practice WHERE review_id = '" + review
                                + "'")
                .getFirst();
    }
}
