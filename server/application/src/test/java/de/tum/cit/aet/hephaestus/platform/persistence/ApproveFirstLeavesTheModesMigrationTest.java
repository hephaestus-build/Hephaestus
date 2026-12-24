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
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * A result sealed under Approve first counted as Automatic does. Its stored mode becomes Automatic, every other sealed
 * mode stays, and no column accepts the old value any more.
 */
@Tag("database")
class ApproveFirstLeavesTheModesMigrationTest {
    private static final String CHANGELOG = "-refactor-approve-first-leaves-the-modes.xml";

    @Test
    void shouldStoreAnApproveFirstSealAsAutomaticAndThenRefuseTheOldValue() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "approve_first_leaves_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        NativePracticeFixture.seedResultParent(database);
        String approveFirst = review(database, 1, "'APPROVE_FIRST'");
        String automatic = review(database, 2, "'AUTOMATIC'");
        String onRequest = review(database, 3, "'ON_REQUEST'");
        String off = review(database, 4, "'OFF'");
        String unsealed = review(database, 5, "NULL");

        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            assertThat(sealedMode(database, approveFirst)).isEqualTo("AUTOMATIC");
            assertThat(sealedMode(database, automatic)).isEqualTo("AUTOMATIC");
            assertThat(sealedMode(database, onRequest)).isEqualTo("ON_REQUEST");
            assertThat(sealedMode(database, off)).isEqualTo("OFF");
            assertThat(sealedMode(database, unsealed)).isNull();

            assertThat(PracticeMigrationFixture.column(database, """
                    SELECT conname || ' ' || convalidated FROM pg_constraint
                    WHERE conname IN ('ck_practice_feedback_mode', 'ck_practice_group_feedback_mode',
                                      'ck_review_practice_sealed_feedback_mode', 'ck_workspace_feedback_mode')
                    ORDER BY conname"""))
                    .containsExactly(
                            "ck_practice_feedback_mode true",
                            "ck_practice_group_feedback_mode true",
                            "ck_review_practice_sealed_feedback_mode true",
                            "ck_workspace_feedback_mode true");
            assertRefused(
                    database,
                    "UPDATE review_practice SET sealed_feedback_mode='APPROVE_FIRST' WHERE review_id='" + off + "'",
                    "ck_review_practice_sealed_feedback_mode");
            assertRefused(
                    database,
                    "UPDATE practice SET feedback_mode='APPROVE_FIRST' WHERE id=978004",
                    "ck_practice_feedback_mode");
            assertRefused(
                    database,
                    "INSERT INTO practice_group(id,workspace_id,slug,name,feedback_mode)"
                            + " VALUES(978301,978001,'old-mode','Old mode','APPROVE_FIRST')",
                    "ck_practice_group_feedback_mode");
            assertRefused(
                    database,
                    "UPDATE workspace SET practice_default_feedback_mode='APPROVE_FIRST' WHERE id=978001",
                    "ck_workspace_feedback_mode");

            // The corrected seal has no safe reverse: the rollback stops and names the backup.
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG))
                    .hasStackTraceContaining("Restore the verified pre-upgrade database backup");
        }
    }

    /**
     * No release can leave such a row: the upgrade that rewrote these three columns stopped every role, and every later
     * server refuses the value. If an admin's own SQL did, the upgrade names the check, changes no mode by itself, and
     * goes on once the row is corrected.
     */
    @Test
    void shouldStopAtAnOldModeInASettingAndGoOnOnceItIsCorrected() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase(
                "approve_first_stops_" + UUID.randomUUID().toString().replace("-", ""));
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        NativePracticeFixture.seedResultParent(database);
        PracticeMigrationFixture.execute(database, """
                UPDATE practice SET feedback_mode='APPROVE_FIRST' WHERE id=978004;
                INSERT INTO practice_group(id,workspace_id,slug,name,feedback_mode)
                VALUES(978301,978001,'old-mode','Old mode','APPROVE_FIRST');
                UPDATE workspace SET practice_default_feedback_mode='APPROVE_FIRST' WHERE id=978001;
                """);

        assertUpgradeStopsAt(database, "ck_practice_feedback_mode");
        assertThat(PracticeMigrationFixture.column(database, "SELECT feedback_mode FROM practice WHERE id=978004"))
                .containsExactly("APPROVE_FIRST");
        PracticeMigrationFixture.execute(database, "UPDATE practice SET feedback_mode='AUTOMATIC' WHERE id=978004");

        assertUpgradeStopsAt(database, "ck_practice_group_feedback_mode");
        PracticeMigrationFixture.execute(
                database, "UPDATE practice_group SET feedback_mode='AUTOMATIC' WHERE id=978301");

        assertUpgradeStopsAt(database, "ck_workspace_feedback_mode");
        PracticeMigrationFixture.execute(
                database, "UPDATE workspace SET practice_default_feedback_mode='AUTOMATIC' WHERE id=978001");

        upgrade(database);
        assertThat(PracticeMigrationFixture.column(database, """
                    SELECT conname FROM pg_constraint
                    WHERE conname IN ('ck_practice_feedback_mode', 'ck_practice_group_feedback_mode',
                                      'ck_review_practice_sealed_feedback_mode', 'ck_workspace_feedback_mode')
                      AND NOT convalidated""")).isEmpty();
    }

    private static void assertUpgradeStopsAt(TestDatabase database, String constraint) {
        assertThatThrownBy(() -> upgrade(database))
                .hasStackTraceContaining("check constraint \"" + constraint + "\"")
                .hasStackTraceContaining("is violated by some row");
    }

    private static void upgrade(TestDatabase database) throws Exception {
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
        }
    }

    private static void assertRefused(TestDatabase database, String sql, String constraint) {
        assertThatThrownBy(() -> PracticeMigrationFixture.execute(database, sql))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining(constraint);
    }

    /** Inserts a finished item review of the seeded practice whose practice holds the sealed {@code mode}. */
    private static String review(TestDatabase database, int n, String mode) {
        String id = "00000000-0000-0000-0000-0000009783%02d".formatted(n);
        PracticeMigrationFixture.execute(database, """
                INSERT INTO review(id,workspace_id,item_id,kind,item_version,origin,status,ordered_at,version_kind,
                                   audience,completed_at)
                VALUES('%1$s',978001,978006,'ITEM','native-v1','REQUEST','COMPLETE',now(),'ITEM_REVISION','PERSONAL',
                       now());
                INSERT INTO review_practice(review_id,workspace_id,practice_id,practice_version_id,status,level,
                                            sealed_feedback_mode)
                VALUES('%1$s',978001,978004,978005,'DONE','ITEM',%2$s);
                """.formatted(id, mode));
        return id;
    }

    private static @Nullable String sealedMode(TestDatabase database, String review) {
        return PracticeMigrationFixture.column(
                        database, "SELECT sealed_feedback_mode FROM review_practice WHERE review_id='" + review + "'")
                .getFirst();
    }
}
