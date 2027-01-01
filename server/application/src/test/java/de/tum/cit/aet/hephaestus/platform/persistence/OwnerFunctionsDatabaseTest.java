package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RowSweepRule;
import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import de.tum.cit.aet.hephaestus.workspaces.PersonalSpaceFixtures;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * The owner functions reach every person's rows while row-level security hides them from the application role. The
 * seeded database turns row-level security on, with no policy, for the kept places of deleted copies and the account
 * exports: the application role then reads none of their rows, as under a policy for another owner. Each test calls one
 * function as the application role on its own copy and reads the outcome as the owner.
 */
@Tag("database")
class OwnerFunctionsDatabaseTest {
    /**
     * Ada (11) and Bo (12, unclaimed) both have a kept place of a deleted copy in workspace 1, and Bo has one in
     * workspace 2. Each has a ready export past its expiry, and Ada has one that is still valid.
     */
    private static final String SEED = """
            BEGIN;
            INSERT INTO workspace (id, account_login, account_type, display_name, slug, status)
            VALUES (1, 'first-org', 'ORG', 'First', 'first-org', 'ACTIVE'),
                   (2, 'second-org', 'ORG', 'Second', 'second-org', 'ACTIVE');
            INSERT INTO account (id, display_name, status) VALUES (11, 'Ada', 'ACTIVE'), (12, 'Bo', 'UNCLAIMED'), (13, 'Cal', 'ACTIVE');
            INSERT INTO feedback_copy_location (workspace_id, copy_id, locator, recorded_at, person_account_id)
            VALUES (1, gen_random_uuid(), 'ada-1', now(), 11),
                   (1, gen_random_uuid(), 'bo-1', now(), 12),
                   (2, gen_random_uuid(), 'bo-2', now(), 12);
            COMMIT;
            BEGIN;
            -- A ready export is inserted only under its owner's export fence, as the export worker publishes it.
            SELECT pg_advisory_xact_lock(hashtext('account-export-sources'), hashtext(CAST(a AS text)) & 63)
            FROM (VALUES (11), (12)) owners(a);
            INSERT INTO account_export (id, account_id, status, expires_at, payload)
            VALUES (21, 11, 'READY', now() - interval '1 hour', '\\x01'),
                   (22, 12, 'READY', now() - interval '1 hour', '\\x01'),
                   (23, 11, 'READY', now() + interval '1 hour', '\\x01');
            COMMIT;
            ALTER TABLE feedback_copy_location ENABLE ROW LEVEL SECURITY;
            ALTER TABLE account_export ENABLE ROW LEVEL SECURITY;
            """;

    private static final TestDatabase SEEDED = seed();

    private static TestDatabase seed() {
        TestDatabase database = PostgreSQLTestContainer.createDatabase("hephaestus_owner_functions");
        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_owner_functions");
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "dev,prod");
        NativeOrganization.seed(database);
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            RowSweepAdmissionDatabaseFixture.installKey(connection);
            jdbc(connection).execute(SEED);
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to seed the owner function database", e);
        }
        return database;
    }

    @Test
    void shouldPurgeTheRowsOfEveryOwnerInTheWorkspaceOnly() throws Exception {
        TestDatabase database = TestDatabaseCleanup.copyDatabase("hephaestus_owner_functions_purge", SEEDED);

        namedInPlans(database);
        changedByAda(database);

        sweepAsApplication(database, RowSweepRule.WORKSPACE_PURGE, 1, null);

        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            JdbcTemplate owner = jdbc(connection);
            assertThat(places(owner)).containsExactly("bo-2 of 12");
            for (String table : List.of(
                    "mentoring_plan",
                    "mentoring_plan_version",
                    "mentoring_plan_person",
                    "mentoring_plan_person_milestone")) {
                assertThat(owner.queryForList("SELECT DISTINCT workspace_id FROM " + table, Long.class))
                        .as(table)
                        .containsExactly(2L);
            }
        }
    }

    /**
     * A published plan in each workspace. Each names Bo in every role, and the one in the first workspace also names Ada
     * as one of its people.
     */
    private static void namedInPlans(TestDatabase database) throws SQLException {
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            jdbc(connection).execute("""
                    INSERT INTO mentoring_plan (id, workspace_id, draft, revision, audience, created_at, updated_at)
                    SELECT CAST('00000000-0000-0000-0000-00000000900' || w AS uuid), w, '{}', 1, 'NAMED_PEOPLE', now(), now()
                    FROM generate_series(1, 2) w;
                    INSERT INTO mentoring_plan_version (plan_id, number, workspace_id, document, published_at)
                    SELECT id, 1, workspace_id, '{}', now() FROM mentoring_plan;
                    UPDATE mentoring_plan SET published_version = 1;
                    INSERT INTO mentoring_plan_person (plan_id, role, account_id, workspace_id, created_at)
                    SELECT id, role, 12, workspace_id, now()
                    FROM mentoring_plan, (VALUES ('AUDIENCE'), ('CONTACT'), ('PUBLISHER')) roles(role);
                    INSERT INTO mentoring_plan_person (plan_id, role, account_id, workspace_id, created_at)
                    SELECT id, 'AUDIENCE', 11, workspace_id, now() FROM mentoring_plan WHERE workspace_id = 1;
                    """);
        }
    }

    /** A milestone of each plan that Ada moved. */
    private static void changedByAda(TestDatabase database) throws SQLException {
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            jdbc(connection).execute("""
                    INSERT INTO mentoring_plan_person_milestone
                        (account_id, plan_id, milestone, workspace_id, days_later, left_out)
                    SELECT 11, id, 'merged', workspace_id, 3, false FROM mentoring_plan;
                    """);
        }
    }

    @Test
    void shouldExpireTheReadyExportsOfEveryOwnerPastTheirExpiry() throws SQLException {
        TestDatabase database = TestDatabaseCleanup.copyDatabase("hephaestus_owner_functions_exports", SEEDED);

        sweepAsApplication(database, "SELECT public.person_row_sweep('EXPIRED_EXPORTS', NULL, NULL, now())");

        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            List<String> exports = jdbc(connection)
                    .query(
                            "SELECT id, status, payload IS NULL AS dropped FROM account_export ORDER BY id",
                            (rs, row) ->
                                    rs.getLong("id") + " " + rs.getString("status") + " " + rs.getBoolean("dropped"));
            assertThat(exports).containsExactly("21 EXPIRED true", "22 EXPIRED true", "23 READY false");
        }
    }

    @Test
    void shouldMoveTheRowsOfTheAbsorbedAccountToTheClaimingAccount() throws Exception {
        TestDatabase database = TestDatabaseCleanup.copyDatabase("hephaestus_owner_functions_absorb", SEEDED);

        namedInPlans(database);

        sweepAsApplication(database, RowSweepRule.ACCOUNT_ABSORB, 12, 11L);

        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            JdbcTemplate owner = jdbc(connection);
            assertThat(places(owner))
                    .as("the kept places of deleted copies follow their account in every workspace")
                    .containsExactly("ada-1 of 11", "bo-1 of 11", "bo-2 of 11");
            assertThat(owner.query(
                            "SELECT workspace_id, role, account_id FROM mentoring_plan_person ORDER BY 1, 2",
                            (rs, row) -> rs.getLong(1) + " " + rs.getString(2) + " " + rs.getLong(3)))
                    .as("the plans name the claiming account, and once where they named both accounts")
                    .containsExactly(
                            "1 AUDIENCE 11",
                            "1 CONTACT 11",
                            "1 PUBLISHER 11",
                            "2 AUDIENCE 11",
                            "2 CONTACT 11",
                            "2 PUBLISHER 11");
        }
    }

    /** Two features added rows to the same rules, each with its own replacement of the whole function. */
    @Test
    void shouldSweepTheKeptPlacesOfDeletedCopiesAndTheCapturedWorkByTheSameRules() throws Exception {
        TestDatabase purged = TestDatabaseCleanup.copyDatabase("sweep_joined_purge", SEEDED);
        seedCaptures(purged);

        sweepAsApplication(purged, RowSweepRule.WORKSPACE_PURGE, 1, null);

        assertThat(keptPlacesAndCaptures(purged))
                .as("the purge takes both from its workspace and neither from another")
                .containsExactly("work 904 of 12", "bo-2 of 12");

        TestDatabase absorbed = TestDatabaseCleanup.copyDatabase("sweep_joined_absorb", SEEDED);
        seedCaptures(absorbed);

        sweepAsApplication(absorbed, RowSweepRule.ACCOUNT_ABSORB, 12, 11L);

        assertThat(keptPlacesAndCaptures(absorbed))
                .as("the kept places follow the claimed account, and the sweep moves no captured work")
                .containsExactly("work 903 of 11", "work 904 of 12", "ada-1 of 11", "bo-1 of 11", "bo-2 of 11");

        TestDatabase expired = TestDatabaseCleanup.copyDatabase("sweep_joined_expiry", SEEDED);
        seedCaptures(expired);

        sweepAsApplication(expired, "SELECT public.person_row_sweep('EXPIRED_CAPTURES', NULL, NULL, now())");

        assertThat(keptPlacesAndCaptures(expired))
                .as("the expiry of captured work takes no kept place")
                .containsExactly("work 903 of 11", "ada-1 of 11", "bo-1 of 12", "bo-2 of 12");
    }

    /** One captured work in each workspace; the one in the second is past its expiry. */
    private static void seedCaptures(TestDatabase database) throws SQLException {
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            JdbcTemplate owner = jdbc(connection);
            insertCapture(owner, 903, 11, 1, 1);
            insertCapture(owner, 904, 12, 2, 400);
        }
    }

    private static List<String> keptPlacesAndCaptures(TestDatabase database) throws SQLException {
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            JdbcTemplate owner = jdbc(connection);
            var rows = new ArrayList<>(owner.queryForList(
                    "SELECT 'work ' || w.id || ' of ' || v.account_id FROM captured_work w"
                            + " JOIN captured_version v ON v.work_id = w.id ORDER BY w.id",
                    String.class));
            rows.addAll(places(owner));
            return rows;
        }
    }

    /**
     * Several change sets replace {@code person_row_sweep} whole, each on top of the one before, so a replacement built
     * on an older body drops a later branch's clause without any conflict. Each rule here shows the effect of its newest
     * clause; a new rule has to add its own.
     */
    @ParameterizedTest
    @EnumSource(RowSweepRule.class)
    void shouldKeepTheNewestEffectOfEveryRule(RowSweepRule rule) throws Exception {
        TestDatabase database =
                TestDatabaseCleanup.copyDatabase("sweep_newest_" + rule.name().toLowerCase(Locale.ROOT), SEEDED);
        switch (rule) {
            case WORKSPACE_PURGE -> {
                // The approved purge also takes a personal space once its erasure has suspended it.
                long space;
                try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
                    JdbcTemplate owner = jdbc(connection);
                    // The seed writes its workspaces with fixed ids, so the sequence starts past them.
                    owner.execute("SELECT setval(pg_get_serial_sequence('workspace', 'id'), 100)");
                    space = PersonalSpaceFixtures.insert(owner, 13);
                    owner.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", space);
                    insertPlace(owner, space, "cal", 13);
                    insertCapture(owner, 901, 13, space, 1);
                    insertCapture(owner, 902, 11, 1, 1);
                }
                sweepAsApplication(database, rule, space, null);
                try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
                    assertThat(places(jdbc(connection))).containsExactly("ada-1 of 11", "bo-1 of 12", "bo-2 of 12");
                    assertThat(jdbc(connection).queryForList("SELECT id FROM captured_work ORDER BY id", Long.class))
                            .as("the captured work goes with its workspace alone")
                            .containsExactly(902L);
                    assertThat(jdbc(connection).queryForList("SELECT work_id FROM captured_version", Long.class))
                            .containsExactly(902L);
                }
            }
            case EXPIRED_CAPTURES -> {
                // One call deletes at most a batch, and a work goes only with its last version.
                try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
                    JdbcTemplate owner = jdbc(connection);
                    for (int n = 0; n < 21; n++) insertCapture(owner, 900 + n, 11, 1, 400);
                    insertCapture(owner, 950, 12, 1, 1);
                }
                try (Connection connection = connect(PostgreSQLTestContainer.asApplication(database))) {
                    assertThat(sweep(jdbc(connection), rule, null, null)).isEqualTo(20);
                }
                try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
                    JdbcTemplate owner = jdbc(connection);
                    assertThat(owner.queryForList("SELECT work_id FROM captured_version ORDER BY work_id", Long.class))
                            .containsExactly(920L, 950L);
                    assertThat(owner.queryForList("SELECT id FROM captured_work ORDER BY id", Long.class))
                            .containsExactly(920L, 950L);
                }
            }
            case EXPIRED_EXPORTS -> {
                // One call expires at most a batch, and an account in erasure keeps its export for the erasure.
                try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
                    jdbc(connection).execute("""
                            BEGIN;
                            SELECT pg_advisory_xact_lock(hashtext('account-export-sources'), hashtext('13') & 63);
                            INSERT INTO account_export (id, account_id, status, expires_at, payload)
                            SELECT 100 + n, 13, 'READY', TIMESTAMPTZ '2000-01-01 00:00:00+00' + n * INTERVAL '1 second',
                                   '\\x01'
                            FROM generate_series(1, 101) n;
                            COMMIT;
                            UPDATE account SET status = 'DELETING' WHERE id = 12;
                            """);
                }
                try (Connection connection = connect(PostgreSQLTestContainer.asApplication(database))) {
                    assertThat(sweep(jdbc(connection), rule, null, null)).isEqualTo(100);
                }
                try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
                    JdbcTemplate owner = jdbc(connection);
                    assertThat(owner.queryForObject(
                                    "SELECT count(*) FROM account_export WHERE status = 'READY' AND expires_at < now()"
                                            + " AND account_id IN (11, 13)",
                                    Long.class))
                            .as("the account in erasure is skipped, and the batch leaves two of the 103 due exports")
                            .isEqualTo(2);
                    assertThat(owner.queryForObject("SELECT status FROM account_export WHERE id = 22", String.class))
                            .isEqualTo("READY");
                }
            }
            case EXPORT_SOURCES_CHANGED -> {
                // Deleting Ada's captured version, through its trigger, expires her export that is still in its window.
                try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
                    JdbcTemplate owner = jdbc(connection);
                    insertCapture(owner, 901, 11, 1, 1);
                    owner.update("DELETE FROM captured_version WHERE work_id = 901");
                    assertThat(owner.queryForObject("SELECT status FROM account_export WHERE id = 23", String.class))
                            .isEqualTo("EXPIRED");
                    assertThat(owner.queryForObject("SELECT status FROM account_export WHERE id = 22", String.class))
                            .isEqualTo("READY");
                }
            }
            case ACCOUNT_ABSORB -> {
                // The claiming account takes the records of what Hephaestus said after a review. Two records of one
                // review become one, with the stronger state.
                try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
                    // The seed has no review.
                    jdbc(connection).execute("""
                            ALTER TABLE review_feedback DROP CONSTRAINT sfk_review_feedback_review;
                            INSERT INTO review_feedback (id, workspace_id, review_id, audience, account_id, state, reason)
                            SELECT gen_random_uuid(), 1, r.review::uuid, 'PERSON', r.account, r.state, r.reason
                            FROM (VALUES
                                ('00000000-0000-0000-0000-00000000f001', 11, 'FEEDBACK', NULL),
                                ('00000000-0000-0000-0000-00000000f001', 12, 'SILENT', 'NOT_WRITTEN'),
                                ('00000000-0000-0000-0000-00000000f002', 11, 'OPEN', NULL),
                                ('00000000-0000-0000-0000-00000000f002', 12, 'SILENT', 'NEWER_REVIEW'),
                                ('00000000-0000-0000-0000-00000000f003', 12, 'OPEN', NULL)
                            ) AS r(review, account, state, reason)
                            """);
                }
                sweepAsApplication(database, rule, 12, 11L);
                try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
                    assertThat(jdbc(connection)
                                    .queryForList(
                                            "SELECT concat_ws(' ', right(review_id::text, 1), account_id, state, reason)"
                                                    + " FROM review_feedback ORDER BY review_id",
                                            String.class))
                            .containsExactly("1 11 FEEDBACK", "2 11 SILENT NEWER_REVIEW", "3 11 OPEN");
                    // It also takes every kept place of the absorbed one.
                    assertThat(places(jdbc(connection))).containsExactly("ada-1 of 11", "bo-1 of 11", "bo-2 of 11");
                }
            }
        }
    }

    @ParameterizedTest
    @MethodSource("rulesThatRequireLifecycleAdmission")
    void shouldRefuseEachLifecycleRuleWithoutAdmission(RowSweepRule rule) throws SQLException {
        var database = TestDatabaseCleanup.copyDatabase(
                "sweep_without_admission_" + rule.name().toLowerCase(Locale.ROOT), SEEDED);
        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(database))) {
            var app = jdbc(connection);
            switch (rule) {
                case WORKSPACE_PURGE -> assertRefused(() -> sweep(app, rule, 1L, null));
                case ACCOUNT_ABSORB -> assertRefused(() -> sweep(app, rule, 12L, 11L));
                default -> throw new AssertionError("Add an unsigned sweep test for " + rule);
            }
        }
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            assertThat(places(jdbc(connection))).containsExactly("ada-1 of 11", "bo-1 of 12", "bo-2 of 12");
        }
    }

    private static Stream<RowSweepRule> rulesThatRequireLifecycleAdmission() {
        return Arrays.stream(RowSweepRule.values()).filter(RowSweepRule::requiresLifecycleAdmission);
    }

    @Test
    void shouldRefuseOrdinaryAppWritesAndAdmissionForADifferentWorkspaceOrTransaction() throws Exception {
        var database = TestDatabaseCleanup.copyDatabase("hephaestus_owner_functions_admission", SEEDED);
        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(database))) {
            var app = jdbc(connection);
            assertThatThrownBy(() -> app.queryForList("SELECT inner_pad FROM lifecycle_private.sweep_key"))
                    .isInstanceOf(DataAccessException.class)
                    .rootCause()
                    .hasMessageContaining("permission denied");
            assertThatThrownBy(() -> app.update("UPDATE lifecycle_private.sweep_key SET inner_pad = outer_pad"))
                    .isInstanceOf(DataAccessException.class)
                    .rootCause()
                    .hasMessageContaining("permission denied");
            app.queryForObject("SELECT set_config('hephaestus.sweep_admission', 'forged', false)", String.class);
            assertRefused(() -> sweep(app, RowSweepRule.WORKSPACE_PURGE, 1L, null));
            assertRefused(() -> sweep(app, RowSweepRule.ACCOUNT_ABSORB, 12L, 11L));
            assertRefused(() -> app.queryForObject("SELECT public.reassign_review_people(11, 12)", Integer.class));

            connection.setAutoCommit(false);
            String proof = RowSweepAdmissionDatabaseFixture.admit(
                    connection, signingKey(database), RowSweepRule.WORKSPACE_PURGE, 1, null);
            assertRefused(() -> sweep(app, RowSweepRule.WORKSPACE_PURGE, 2L, null));
            connection.rollback();
            app.queryForObject("SELECT set_config('hephaestus.sweep_admission', ?, true)", String.class, proof);
            assertRefused(() -> sweep(app, RowSweepRule.WORKSPACE_PURGE, 1L, null));
            connection.rollback();

            RowSweepAdmissionDatabaseFixture.admit(
                    connection, signingKey(database), RowSweepRule.ACCOUNT_ABSORB, 12, 11L);
            assertRefused(() -> sweep(app, RowSweepRule.ACCOUNT_ABSORB, 12L, 13L));
        }
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            assertThat(places(jdbc(connection))).containsExactly("ada-1 of 11", "bo-1 of 12", "bo-2 of 12");
        }
    }

    /**
     * The approved purge sweep takes a personal space only once its owner's erasure suspended it (#5094). An active
     * personal space is refused, also with a valid approval, so no purge reaches a space that its owner still uses.
     */
    @Test
    void shouldSweepAPersonalSpaceOnlyOnceItsErasureSuspendedIt() throws Exception {
        var database = TestDatabaseCleanup.copyDatabase("hephaestus_owner_functions_personal", SEEDED);
        try (Connection owner = connect(PostgreSQLTestContainer.asOwner(database))) {
            jdbc(owner).execute("""
                    INSERT INTO workspace (id, account_login, account_type, display_name, slug, status, kind,
                        personal_account_id)
                    VALUES (3, 'me--aaaaaaaaaaaaaaac', 'USER', 'Personal space', 'me--aaaaaaaaaaaaaaac', 'ACTIVE',
                        'PERSONAL', 13);
                    """);
            insertPlace(jdbc(owner), 3, "cal", 13);
        }
        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(database))) {
            var app = jdbc(connection);
            connection.setAutoCommit(false);
            RowSweepAdmissionDatabaseFixture.admit(
                    connection, signingKey(database), RowSweepRule.WORKSPACE_PURGE, 3, null);
            assertThatThrownBy(() -> sweep(app, RowSweepRule.WORKSPACE_PURGE, 3L, null))
                    .isInstanceOf(DataAccessException.class)
                    .rootCause()
                    .hasMessageContaining("workspace is unavailable for purge");
            connection.rollback();
        }
        try (Connection owner = connect(PostgreSQLTestContainer.asOwner(database))) {
            jdbc(owner).update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = 3");
        }
        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(database))) {
            var app = jdbc(connection);
            connection.setAutoCommit(false);
            RowSweepAdmissionDatabaseFixture.admit(
                    connection, signingKey(database), RowSweepRule.WORKSPACE_PURGE, 3, null);
            sweep(app, RowSweepRule.WORKSPACE_PURGE, 3L, null);
            connection.commit();
        }
        try (Connection owner = connect(PostgreSQLTestContainer.asOwner(database))) {
            assertThat(places(jdbc(owner))).containsExactly("ada-1 of 11", "bo-1 of 12", "bo-2 of 12");
        }
    }

    @Test
    void shouldRefuseAnOldApprovalAfterTheDatabaseOwnerReplacesItsSigningKey() throws Exception {
        var database = TestDatabaseCleanup.copyDatabase("hephaestus_owner_functions_key_reset", SEEDED);
        try (Connection ownerConnection = connect(PostgreSQLTestContainer.asOwner(database));
                Connection appConnection = connect(PostgreSQLTestContainer.asApplication(database))) {
            var owner = jdbc(ownerConnection);
            var app = jdbc(appConnection);
            appConnection.setAutoCommit(false);
            RowSweepAdmissionDatabaseFixture.admit(
                    appConnection, signingKey(database), RowSweepRule.WORKSPACE_PURGE, 1, null);

            ownerConnection.setAutoCommit(false);
            owner.update("DELETE FROM public.system_secret WHERE name = 'owner-sweep-admission'");
            owner.update("DELETE FROM lifecycle_private.sweep_key");
            ownerConnection.commit();
            ownerConnection.setAutoCommit(true);
            byte[] replacement = RowSweepAdmissionDatabaseFixture.installKey(ownerConnection);

            assertRefused(() -> sweep(app, RowSweepRule.WORKSPACE_PURGE, 1L, null));
            appConnection.rollback();
            RowSweepAdmissionDatabaseFixture.admit(appConnection, replacement, RowSweepRule.WORKSPACE_PURGE, 1, null);
            assertThat(sweep(app, RowSweepRule.WORKSPACE_PURGE, 1L, null)).isPositive();
            appConnection.commit();

            assertThat(places(owner)).containsExactly("bo-2 of 12");
        }
    }

    @Test
    void shouldKeepMaintenanceAwayFromAnAccountDuringAndAfterErasure() throws SQLException {
        var database = TestDatabaseCleanup.copyDatabase("hephaestus_owner_functions_erasure", SEEDED);
        try (Connection ownerConnection = connect(PostgreSQLTestContainer.asOwner(database));
                Connection appConnection = connect(PostgreSQLTestContainer.asApplication(database))) {
            var owner = jdbc(ownerConnection);
            var app = jdbc(appConnection);
            ownerConnection.setAutoCommit(false);
            owner.update("UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = 12");

            assertThat(sweep(app, RowSweepRule.EXPIRED_EXPORTS, null, null)).isEqualTo(1);
            ownerConnection.commit();

            assertThat(sweep(app, RowSweepRule.EXPIRED_EXPORTS, null, null)).isZero();
            owner.update("UPDATE account SET status = 'DELETED' WHERE id = 12");
            ownerConnection.commit();

            assertThat(sweep(app, RowSweepRule.EXPIRED_EXPORTS, null, null)).isZero();
            assertThat(owner.queryForObject(
                            "SELECT status FROM account_export WHERE id = 22 AND payload IS NOT NULL", String.class))
                    .isEqualTo("READY");
        }
    }

    @Test
    void shouldRefuseAnAdmittedClaimWhenErasureWinsTheAccountLock() throws Exception {
        var database = TestDatabaseCleanup.copyDatabase("hephaestus_owner_functions_claim_race", SEEDED);
        try (Connection ownerConnection = connect(PostgreSQLTestContainer.asOwner(database));
                Connection appConnection = connect(PostgreSQLTestContainer.asApplication(database))) {
            var owner = jdbc(ownerConnection);
            var app = jdbc(appConnection);
            ownerConnection.setAutoCommit(false);
            appConnection.setAutoCommit(false);
            RowSweepAdmissionDatabaseFixture.admit(
                    appConnection, signingKey(database), RowSweepRule.ACCOUNT_ABSORB, 12, 11L);
            int appPid = Objects.requireNonNull(app.queryForObject("SELECT pg_backend_pid()", Integer.class));
            owner.update("UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = 12");
            var claim = CompletableFuture.runAsync(
                    () -> assertThatThrownBy(() -> sweep(app, RowSweepRule.ACCOUNT_ABSORB, 12L, 11L))
                            .isInstanceOf(DataAccessException.class)
                            .rootCause()
                            .hasMessageContaining("only an unclaimed account is absorbed"));
            try {
                await().atMost(Duration.ofSeconds(10))
                        .until(() -> Boolean.TRUE.equals(owner.queryForObject(
                                "SELECT pg_backend_pid() = ANY (pg_blocking_pids(?))", Boolean.class, appPid)));
            } finally {
                ownerConnection.commit();
                claim.get(10, TimeUnit.SECONDS);
            }
            assertThat(places(owner)).containsExactly("ada-1 of 11", "bo-1 of 12", "bo-2 of 12");
        }
    }

    private static void assertRefused(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .isInstanceOfSatisfying(SQLException.class, refusal -> {
                    assertThat(refusal.getSQLState()).isEqualTo("55000");
                    assertThat(refusal.getMessage()).contains("lifecycle admission required");
                });
    }

    @Test
    void shouldRefuseAnUnknownRule() throws SQLException {
        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(SEEDED))) {
            JdbcTemplate app = jdbc(connection);
            assertThatThrownBy(() -> app.queryForObject(
                            "SELECT public.person_row_sweep('SOMETHING_ELSE', 1, NULL, NULL)", Long.class))
                    .isInstanceOf(DataAccessException.class)
                    .rootCause()
                    .hasMessageContaining("unknown rule SOMETHING_ELSE");
        }
    }

    /**
     * Every registered rule reaches its own branch. A purge requires admission, an expiry before any export changes
     * no row, an account cannot be absorbed into itself, and a change of export sources runs only from its triggers.
     */
    @ParameterizedTest
    @EnumSource(RowSweepRule.class)
    void shouldAnswerEveryRegisteredRuleThroughItsOwnBranch(RowSweepRule rule) throws SQLException {
        var arguments = switch (rule) {
            case WORKSPACE_PURGE -> new @Nullable Object[] {rule.name(), -1L, null, null};
            case EXPIRED_CAPTURES -> new @Nullable Object[] {rule.name(), null, null, "-infinity"};
            case EXPIRED_EXPORTS -> new @Nullable Object[] {rule.name(), null, null, "-infinity"};
            case ACCOUNT_ABSORB -> new @Nullable Object[] {rule.name(), 11L, 11L, null};
            case EXPORT_SOURCES_CHANGED -> new @Nullable Object[] {rule.name(), -1L, null, null};
        };
        var refusal = switch (rule) {
            case WORKSPACE_PURGE -> Optional.of("lifecycle admission required");
            case EXPIRED_CAPTURES, EXPIRED_EXPORTS -> Optional.<String>empty();
            case ACCOUNT_ABSORB -> Optional.of("ACCOUNT_ABSORB needs two different accounts");
            case EXPORT_SOURCES_CHANGED -> Optional.of("runs only from the triggers of its sources");
        };
        String call = "SELECT public.person_row_sweep(?, ?::bigint, ?::bigint, ?::timestamptz)";
        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(SEEDED))) {
            connection.setAutoCommit(false);
            try {
                JdbcTemplate app = jdbc(connection);
                if (refusal.isEmpty()) {
                    assertThat(app.queryForObject(call, Long.class, arguments)).isZero();
                } else {
                    assertThatThrownBy(() -> app.queryForObject(call, Long.class, arguments))
                            .isInstanceOf(DataAccessException.class)
                            .rootCause()
                            .hasMessageContaining(refusal.get());
                }
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void shouldRegisterEveryBranchOfTheInstalledFunction() throws SQLException {
        assertBranchesRegistered(SEEDED);
    }

    @Test
    void shouldFindABranchThatOnlyTheDatabaseHas() throws SQLException {
        TestDatabase database = TestDatabaseCleanup.copyDatabase("hephaestus_owner_functions_branch", SEEDED);
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            JdbcTemplate owner = jdbc(connection);
            String definition = Objects.requireNonNull(owner.queryForObject(
                    "SELECT pg_get_functiondef(p.oid) FROM pg_proc p WHERE p.proname = 'person_row_sweep'",
                    String.class));
            owner.execute(definition.replace(
                    "IF rule = 'WORKSPACE_PURGE' THEN",
                    "IF rule = 'DATABASE_ONLY_V2' THEN RETURN 0; ELSIF rule = 'WORKSPACE_PURGE' THEN"));
        }

        assertThatThrownBy(() -> assertBranchesRegistered(database))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("DATABASE_ONLY_V2");
    }

    /**
     * The installed function answers exactly the registered rules. Each branch tests its name as {@code rule = 'NAME'}, so
     * the branches are read from the function's source.
     */
    private static void assertBranchesRegistered(TestDatabase database) throws SQLException {
        try (Connection connection = connect(database)) {
            JdbcTemplate jdbc = jdbc(connection);
            assertThat(branches(jdbc, "person_row_sweep", "rule"))
                    .as("branches of person_row_sweep")
                    .isEqualTo(names(RowSweepRule.values()));
        }
    }

    private static void insertPlace(JdbcTemplate owner, long workspace, String locator, long account) {
        owner.update(
                "INSERT INTO feedback_copy_location (workspace_id, copy_id, locator, recorded_at, person_account_id)"
                        + " VALUES (?, gen_random_uuid(), ?, now(), ?)",
                workspace,
                locator,
                account);
    }

    /** The kept places of deleted copies, each with the account that it belongs to. */
    private static List<@Nullable String> places(JdbcTemplate owner) {
        return owner.queryForList(
                "SELECT locator || ' of ' || person_account_id FROM feedback_copy_location ORDER BY locator",
                String.class);
    }

    /** A captured work with one version that is this old and expires 90 days after its capture. */
    private static void insertCapture(JdbcTemplate owner, long work, long account, long workspace, int ageDays) {
        owner.update(
                "INSERT INTO captured_work (id, workspace_id, kind, source_key, created_at)"
                        + " VALUES (?, ?, 'design.board', gen_random_uuid(), now())",
                work,
                workspace);
        owner.update(
                "INSERT INTO captured_version (id, workspace_id, account_id, work_id, sequence_number, request_key,"
                        + " content, content_sha256, normalizer_id, normalizer_version, extent, captured_at, expires_at)"
                        + " SELECT gen_random_uuid(), ?, ?, ?, 1, gen_random_uuid(), '\\x01', repeat('0', 64),"
                        + " 'figma-selection', 1, 'WHOLE_PAGE', at, at + interval '90 days'"
                        + " FROM (SELECT now() - make_interval(days => ?) AS at) captured",
                workspace,
                account,
                work,
                ageDays);
    }

    private static Set<String> branches(JdbcTemplate jdbc, String function, String parameter) {
        Pattern branch = Pattern.compile("\\b" + parameter + "\\s*=\\s*'([^']*)'");
        return jdbc
                .queryForList(
                        "SELECT prosrc FROM pg_proc WHERE proname = ? AND pronamespace = 'public'::regnamespace",
                        String.class,
                        function)
                .stream()
                .flatMap(source -> branch.matcher(source).results().map(match -> match.group(1)))
                .collect(Collectors.toSet());
    }

    private static Set<String> names(Enum<?>[] registered) {
        return Arrays.stream(registered).map(Enum::name).collect(Collectors.toSet());
    }

    @Test
    void shouldRefuseToAbsorbAnAccountIntoItselfAndKeepItsRows() throws SQLException {
        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(SEEDED))) {
            assertThatThrownBy(() -> jdbc(connection)
                            .queryForObject(
                                    "SELECT public.person_row_sweep('ACCOUNT_ABSORB', 12, 12, NULL)", Long.class))
                    .isInstanceOf(DataAccessException.class)
                    .rootCause()
                    .hasMessageContaining("two different accounts");
        }
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(SEEDED))) {
            assertThat(places(jdbc(connection))).containsExactly("ada-1 of 11", "bo-1 of 12", "bo-2 of 12");
        }
    }

    @Test
    void shouldRefuseToAbsorbAnAccountThatIsNotUnclaimedAndKeepItsRows() throws Exception {
        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(SEEDED))) {
            connection.setAutoCommit(false);
            RowSweepAdmissionDatabaseFixture.admit(
                    connection, signingKey(SEEDED), RowSweepRule.ACCOUNT_ABSORB, 11, 12L);
            assertThatThrownBy(() -> jdbc(connection)
                            .queryForObject(
                                    "SELECT public.person_row_sweep('ACCOUNT_ABSORB', 11, 12, NULL)", Long.class))
                    .isInstanceOf(DataAccessException.class)
                    .rootCause()
                    .hasMessageContaining("only an unclaimed account is absorbed");
        }
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(SEEDED))) {
            assertThat(places(jdbc(connection))).containsExactly("ada-1 of 11", "bo-1 of 12", "bo-2 of 12");
        }
    }

    @Test
    void shouldRefuseTheSweepToARoleWithoutTheGrant() throws SQLException {
        try (Connection connection = connect(SEEDED)) {
            JdbcTemplate stranger = jdbc(connection);
            stranger.execute("DO $$ BEGIN CREATE ROLE owner_function_stranger; EXCEPTION WHEN duplicate_object THEN"
                    + " NULL; END $$");
            stranger.execute("SET ROLE owner_function_stranger");
            assertThatThrownBy(() -> stranger.queryForObject(
                            "SELECT public.person_row_sweep('EXPIRED_EXPORTS', NULL, NULL, now())", Long.class))
                    .isInstanceOf(DataAccessException.class)
                    .rootCause()
                    .hasMessageContaining("permission denied");
            stranger.execute("RESET ROLE");
        }
    }

    private static void sweepAsApplication(TestDatabase database, String call) throws SQLException {
        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(database))) {
            Long changed = jdbc(connection).queryForObject(call, Long.class);
            assertThat(Objects.requireNonNull(changed))
                    .as("rows the sweep changed")
                    .isPositive();
        }
    }

    private static int sweep(JdbcTemplate app, RowSweepRule rule, @Nullable Long subject, @Nullable Long other) {
        return Objects.requireNonNull(app.queryForObject(
                "SELECT public.person_row_sweep(?, ?::bigint, ?::bigint, now())",
                Integer.class,
                rule.name(),
                subject,
                other));
    }

    private static byte[] signingKey(TestDatabase database) throws SQLException {
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            return RowSweepAdmissionDatabaseFixture.installKey(connection);
        }
    }

    private static void sweepAsApplication(TestDatabase database, RowSweepRule rule, long subject, @Nullable Long other)
            throws Exception {
        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(database))) {
            connection.setAutoCommit(false);
            RowSweepAdmissionDatabaseFixture.admit(connection, signingKey(database), rule, subject, other);
            assertThat(sweep(jdbc(connection), rule, subject, other)).isPositive();
            connection.commit();
        }
    }

    private static Connection connect(TestDatabase database) throws SQLException {
        return DriverManager.getConnection(
                NativeOrganization.jdbcUrl(database), database.username(), database.password());
    }

    private static JdbcTemplate jdbc(Connection connection) {
        return new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    }
}
