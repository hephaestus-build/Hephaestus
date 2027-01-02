package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.RowSweepRule;
import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.ReadyExportFence;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * What a merge of two accounts and a purge do with the rows of sessions and with the profile, as the application role.
 * Ada (11) claims Bo (12). Bo has no membership. Bo has a closed Mentor in workspace 1, and both have one in workspace 2.
 */
@Tag("database")
class SessionAndProfileMergeDatabaseTest {
    private static final UUID ADA_NOTE = UUID.fromString("00000000-0000-0000-0000-00000000a001");
    private static final UUID BO_NOTE = UUID.fromString("00000000-0000-0000-0000-00000000b001");
    private static final UUID EARLIER_NOTE = UUID.fromString("00000000-0000-0000-0000-00000000c001");
    private static final UUID ADA_WISH = UUID.fromString("00000000-0000-0000-0000-00000000a002");
    private static final UUID BO_WISH = UUID.fromString("00000000-0000-0000-0000-00000000b002");
    private static final UUID BO_GOAL = UUID.fromString("00000000-0000-0000-0000-00000000b003");

    private static final UUID ADA_FOCUS = UUID.fromString("00000000-0000-0000-0000-00000000a004");
    private static final UUID BO_FOCUS = UUID.fromString("00000000-0000-0000-0000-00000000b004");

    private static final TestDatabase SEEDED = seed();

    private static TestDatabase seed() {
        var database = PostgreSQLTestContainer.createDatabase("hephaestus_session_merge");
        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_session_merge");
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "dev,prod");
        NativeOrganization.seed(database);
        NativeOrganization.workspaces(database, 1, 2);
        try (var connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            RowSweepAdmissionDatabaseFixture.installKey(connection);
            var owner = jdbc(connection);
            owner.execute("""
                    INSERT INTO account (id, display_name, status) VALUES (11, 'Ada', 'ACTIVE'), (12, 'Bo', 'UNCLAIMED');
                    INSERT INTO session (address, workspace_id, account_id, state)
                    VALUES ('personal:1/12', 1, 12, 'CLOSED'), ('personal:2/12', 2, 12, 'OPEN'),
                           ('personal:2/11', 2, 11, 'OPEN'), ('shared:5', 1, NULL, 'OPEN');
                    INSERT INTO own_note (id, account_id, text, revision, joined_ids)
                    VALUES ('00000000-0000-0000-0000-00000000a001', 11, 'I lead payments', 1, '{}'),
                           ('00000000-0000-0000-0000-00000000b001', 12, 'I am new to Java', 1,
                            '{00000000-0000-0000-0000-00000000c001}');
                    INSERT INTO feedback_preference (id, account_id, words)
                    VALUES ('00000000-0000-0000-0000-00000000a002', 11, 'Short'),
                           ('00000000-0000-0000-0000-00000000b002', 12, 'Long');
                    INSERT INTO plan_goal (id, account_id, words, started_by, state)
                    VALUES ('00000000-0000-0000-0000-00000000b003', 12, 'Review faster', 'PERSON', 'ACTIVE');
                    INSERT INTO learning_entry (id, workspace_id, type, key, position) VALUES (21, 2, 'COMPETENCY', 'testing', 0);
                    INSERT INTO plan_goal (id, account_id, words, workspace_id, outcome_id, outcome_chosen_as, started_by, state)
                    VALUES ('00000000-0000-0000-0000-00000000a004', 11, NULL, 2, 21, 'Testing', 'PERSON', 'ACTIVE'),
                           ('00000000-0000-0000-0000-00000000b004', 12, 'Small tests', 2, 21, 'Testing', 'PERSON', 'ACTIVE');
                    """);
            for (long account : List.of(11L, 12L)) {
                owner.queryForObject(
                        ReadyExportFence.CTE
                                + "INSERT INTO account_export(account_id, status, expires_at, payload)"
                                + " SELECT ?, 'READY', now() + interval '1 day', '\\x01' FROM fence RETURNING id",
                        Long.class,
                        account,
                        account);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to seed the session merge database", e);
        }
        return database;
    }

    @Test
    void shouldNameEveryStoreOfTheAbsorbedAccountAndKeepARowForTheMentorThatStays() throws Exception {
        var database = TestDatabaseCleanup.copyDatabase("hephaestus_session_merge_absorb", SEEDED);
        try (var connection = connect(PostgreSQLTestContainer.asApplication(database))) {
            connection.setAutoCommit(false);
            admit(database, connection, RowSweepRule.ACCOUNT_ABSORB, 12, 11L);
            var app = jdbc(connection);
            assertThat(app.queryForList(
                            "SELECT address FROM public.take_sessions('ACCOUNT_ABSORB', 12, 11) ORDER BY address",
                            String.class))
                    .containsExactly("personal:1/12", "personal:2/12");
            app.queryForObject("SELECT public.person_row_sweep('ACCOUNT_ABSORB', 12, 11, NULL)", Integer.class);
            connection.commit();
        }
        try (var connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            var owner = jdbc(connection);
            assertThat(owner.queryForList("SELECT address || ' ' || state FROM session ORDER BY address", String.class))
                    .containsExactly("personal:1/11 CLOSED", "personal:2/11 OPEN", "shared:5 OPEN");
            assertThat(owner.queryForObject("SELECT text FROM own_note", String.class))
                    .isEqualTo("I lead payments\n\nI am new to Java");
            assertThat(owner.queryForList("SELECT id FROM own_note", UUID.class))
                    .containsExactly(ADA_NOTE);
            assertThat(owner.queryForList("SELECT unnest(joined_ids) FROM own_note", UUID.class))
                    .as("a deletion of the note names each note that it took in")
                    .containsExactly(BO_NOTE, EARLIER_NOTE);
            assertThat(owner.queryForList("SELECT id FROM feedback_preference", UUID.class))
                    .containsExactly(ADA_WISH);
            assertThat(owner.queryForList("SELECT unnest(joined_ids) FROM feedback_preference", UUID.class))
                    .containsExactly(BO_WISH);
            assertThat(owner.queryForList("SELECT id FROM plan_goal WHERE account_id = 11", UUID.class))
                    .containsExactlyInAnyOrder(BO_GOAL, ADA_FOCUS, BO_FOCUS);
            assertThat(owner.queryForList("SELECT id FROM plan_goal WHERE state = 'ENDED'", UUID.class))
                    .as("one goal for an outcome stays active, and the words of the other one stay too")
                    .containsExactly(BO_FOCUS);
            assertThat(owner.queryForList("SELECT status FROM account_export", String.class))
                    .as("the ready exports of both accounts end, because the rows of both changed")
                    .containsExactly("EXPIRED", "EXPIRED");
        }
    }

    @Test
    void shouldGiveTheClaimingAccountTheRowsThatOnlyTheAbsorbedAccountHas() throws Exception {
        var database = TestDatabaseCleanup.copyDatabase("hephaestus_session_merge_transfer", SEEDED);
        try (var connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            // The seed has no connection.
            jdbc(connection).execute("""
                    DELETE FROM own_note WHERE account_id = 11;
                    DELETE FROM feedback_preference WHERE account_id = 11;
                    INSERT INTO artifact (workspace_id, id, request_key, state, created_at)
                    VALUES (1, '00000000-0000-0000-0000-00000000b005', 'step', 'expired', now());
                    INSERT INTO artifact_dependency (workspace_id, artifact_id, ordinal, account_id)
                    VALUES (1, '00000000-0000-0000-0000-00000000b005', 0, 12);
                    ALTER TABLE personal_message_place
                        DROP CONSTRAINT personal_message_place_connection_id_workspace_id_fkey;
                    INSERT INTO personal_message_place
                        (id, workspace_id, account_id, connection_id, channel, sender, native_id, revision)
                    VALUES (gen_random_uuid(), 1, 12, 1, 'D1', 'U1', '1', '1');
                    """);
        }
        try (var connection = connect(PostgreSQLTestContainer.asApplication(database))) {
            connection.setAutoCommit(false);
            admit(database, connection, RowSweepRule.ACCOUNT_ABSORB, 12, 11L);
            jdbc(connection)
                    .queryForObject("SELECT public.person_row_sweep('ACCOUNT_ABSORB', 12, 11, NULL)", Integer.class);
            connection.commit();
        }
        try (var connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            for (String table :
                    List.of("own_note", "feedback_preference", "artifact_dependency", "personal_message_place"))
                assertThat(jdbc(connection).queryForList("SELECT account_id FROM " + table, Long.class))
                        .as(table)
                        .containsExactly(11L);
        }
    }

    @Test
    void shouldKeepWhatEitherSessionMustStillEndAndBringNothingBackWhenItRunsAgain() throws Exception {
        var database = TestDatabaseCleanup.copyDatabase("hephaestus_session_merge_copies", SEEDED);
        NativeOrganization.workspaces(database, 3, 4, 5, 6, 7);
        try (var connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            jdbc(connection).execute("""
                    INSERT INTO session (address, workspace_id, account_id, copies_gone_from, copies_gone_to,
                        copies_gone_items)
                    VALUES ('personal:3/12', 3, 12, '2026-12-02Z', '2026-12-05Z', '{7}'),
                           ('personal:3/11', 3, 11, NULL, NULL, NULL),
                           ('personal:4/12', 4, 12, NULL, NULL, NULL),
                           ('personal:4/11', 4, 11, '2026-12-03Z', '2026-12-06Z', '{8}'),
                           ('personal:5/12', 5, 12, '2026-12-02Z', '2026-12-05Z', '{8,9}'),
                           ('personal:5/11', 5, 11, '2026-12-03Z', '2026-12-06Z', '{7,8}'),
                           ('personal:6/12', 6, 12, '2026-12-02Z', '2026-12-05Z', NULL),
                           ('personal:7/12', 7, 12, '2026-12-02Z', '2026-12-05Z', '{7}'),
                           ('personal:7/11', 7, 11, '2026-12-03Z', '2026-12-06Z', NULL);
                    """);
        }
        assertThat(absorbSessions(database)).hasSize(7);
        // Workspaces 1 and 2: neither session had something to end, with a new row and with one that was there.
        assertThat(copiesGone(database))
                .containsExactly(
                        "personal:1/11 -",
                        "personal:2/11 -",
                        "personal:3/11 02-05 {7}",
                        "personal:4/11 03-06 {8}",
                        "personal:5/11 02-06 {7,8,9}",
                        "personal:6/11 02-05",
                        "personal:7/11 02-06");

        try (var connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            jdbc(connection)
                    .update(
                            "UPDATE session SET copies_gone_from = NULL, copies_gone_to = NULL, copies_gone_items = NULL"
                                    + " WHERE address = 'personal:3/11'");
        }
        assertThat(absorbSessions(database)).isEmpty();
        assertThat(copiesGone(database))
                .as("a session that has confirmed has nothing to end again, and the others keep theirs")
                .containsExactly(
                        "personal:1/11 -",
                        "personal:2/11 -",
                        "personal:3/11 -",
                        "personal:4/11 03-06 {8}",
                        "personal:5/11 02-06 {7,8,9}",
                        "personal:6/11 02-05",
                        "personal:7/11 02-06");
    }

    /** The Mentor that stays has no row in workspace 1 yet, so only the row that goes can hold the erasure. */
    @Test
    void shouldKeepTheEndThatAnErasureStillWritesWhenTheMergeStarts() throws Exception {
        var database = TestDatabaseCleanup.copyDatabase("hephaestus_session_merge_open", SEEDED);
        try (var erasure = connect(PostgreSQLTestContainer.asOwner(database));
                var observer = connect(PostgreSQLTestContainer.asOwner(database))) {
            erasure.setAutoCommit(false);
            jdbc(erasure).update("""
                    UPDATE session SET copies_gone_from = '2026-12-02Z', copies_gone_to = '2026-12-05Z', copies_gone_items = '{7}'
                    WHERE address = 'personal:1/12'
                    """);
            int holder = Objects.requireNonNull(jdbc(erasure).queryForObject("SELECT pg_backend_pid()", Integer.class));
            var merge = CompletableFuture.supplyAsync(() -> {
                try {
                    return absorbSessions(database);
                } catch (Exception failure) {
                    throw new CompletionException(failure);
                }
            });
            try {
                Awaitility.await()
                        .atMost(Duration.ofSeconds(30))
                        .until(() -> merge.isDone()
                                || Boolean.TRUE.equals(jdbc(observer)
                                        .queryForObject(
                                                "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE datname = current_database()"
                                                        + " AND ? = ANY (pg_blocking_pids(pid)))",
                                                Boolean.class,
                                                holder)));
                assertThat(merge).as("the merge waits for the erasure").isNotDone();
            } finally {
                erasure.commit();
            }
            assertThat(merge.get(30, TimeUnit.SECONDS)).hasSize(2);
        }
        assertThat(copiesGone(database)).containsExactly("personal:1/11 02-05 {7}", "personal:2/11 -");
    }

    private static List<@Nullable String> absorbSessions(TestDatabase database) throws Exception {
        try (var connection = connect(PostgreSQLTestContainer.asApplication(database))) {
            connection.setAutoCommit(false);
            admit(database, connection, RowSweepRule.ACCOUNT_ABSORB, 12, 11L);
            var taken = jdbc(connection)
                    .queryForList("SELECT address FROM public.take_sessions('ACCOUNT_ABSORB', 12, 11)", String.class);
            connection.commit();
            return taken;
        }
    }

    private static List<@Nullable String> copiesGone(TestDatabase database) throws Exception {
        try (var connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            return jdbc(connection).queryForList("""
                    SELECT address || ' ' || COALESCE(to_char(copies_gone_from AT TIME ZONE 'UTC', 'DD') || '-'
                        || to_char(copies_gone_to AT TIME ZONE 'UTC', 'DD') || COALESCE(' ' || copies_gone_items::text, ''), '-')
                    FROM session WHERE account_id = 11 ORDER BY address
                    """, String.class);
        }
    }

    @Test
    void shouldTakeTheSessionsOfAPurgedWorkspaceOnly() throws Exception {
        var database = TestDatabaseCleanup.copyDatabase("hephaestus_session_merge_purge", SEEDED);
        try (var connection = connect(PostgreSQLTestContainer.asApplication(database))) {
            connection.setAutoCommit(false);
            // A personal space is purged while the account of its owner is bound.
            jdbc(connection).queryForObject("SELECT set_config('hephaestus.owner_account', '11', true)", String.class);
            admit(database, connection, RowSweepRule.WORKSPACE_PURGE, 1, null);
            assertThat(jdbc(connection)
                            .queryForList(
                                    "SELECT address FROM public.take_sessions('WORKSPACE_PURGE', 1, NULL) ORDER BY 1",
                                    String.class))
                    .containsExactly("personal:1/12", "shared:5");
            connection.commit();
        }
        try (var connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            assertThat(jdbc(connection).queryForList("SELECT address FROM session ORDER BY address", String.class))
                    .containsExactly("personal:2/11", "personal:2/12");
        }
    }

    @Test
    void shouldTakeNothingWithoutTheAdmissionOfThisPurge() throws Exception {
        try (var connection = connect(PostgreSQLTestContainer.asApplication(SEEDED))) {
            connection.setAutoCommit(false);
            admit(SEEDED, connection, RowSweepRule.WORKSPACE_PURGE, 1, null);
            assertThatThrownBy(() -> jdbc(connection)
                            .queryForList(
                                    "SELECT address FROM public.take_sessions('WORKSPACE_PURGE', 2, NULL)",
                                    String.class))
                    .isInstanceOf(DataAccessException.class)
                    .rootCause()
                    .hasMessageContaining("lifecycle admission required");
            connection.rollback();
        }
    }

    @Test
    void shouldShowAPersonOnlyTheirOwnProfileAndSessions() throws Exception {
        try (var connection = connect(PostgreSQLTestContainer.asApplication(SEEDED))) {
            connection.setAutoCommit(false);
            var app = jdbc(connection);
            for (String table : List.of("session", "own_note", "feedback_preference", "plan_goal")) {
                assertThatThrownBy(() -> app.queryForObject("SELECT count(*) FROM " + table, Long.class))
                        .as("%s without a bound owner", table)
                        .hasStackTraceContaining("is bound");
                connection.rollback();
            }
            app.queryForObject("SELECT set_config('hephaestus.owner_account', '11', true)", String.class);
            assertThat(app.queryForList("SELECT address FROM session", String.class))
                    .containsExactly("personal:2/11");
            assertThat(app.queryForList("SELECT id FROM own_note", UUID.class)).containsExactly(ADA_NOTE);
            assertThat(app.queryForList("SELECT id FROM plan_goal", UUID.class)).containsExactly(ADA_FOCUS);
            connection.rollback();
        }
    }

    private static void admit(
            TestDatabase database, Connection application, RowSweepRule rule, long subject, @Nullable Long other)
            throws Exception {
        byte[] key;
        try (var owner = connect(PostgreSQLTestContainer.asOwner(database))) {
            key = RowSweepAdmissionDatabaseFixture.installKey(owner);
        }
        RowSweepAdmissionDatabaseFixture.admit(application, key, rule, subject, other);
    }

    private static Connection connect(TestDatabase database) throws SQLException {
        return DriverManager.getConnection(
                NativeOrganization.jdbcUrl(database), database.username(), database.password());
    }

    private static JdbcTemplate jdbc(Connection connection) {
        return new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    }
}
