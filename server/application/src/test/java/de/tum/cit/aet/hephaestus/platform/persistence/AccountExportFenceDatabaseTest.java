package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.ReadyExportFence;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * The export fence's two guards in the database: the application cannot call the rule that expires an account's ready
 * exports outside the triggers of its sources, and no session inserts or publishes a ready export without the owner's
 * export fence.
 */
@Tag("database")
class AccountExportFenceDatabaseTest {

    private static final long OWNER = 979401;

    private static final TestDatabase INSTALLED = install();

    private static TestDatabase install() {
        TestDatabase database = PostgreSQLTestContainer.createDatabase("hephaestus_export_fence");
        PostgreSQLTestContainer.applyDatabaseRoles("hephaestus_export_fence");
        PostgreSQLTestContainer.migrateDatabase(PostgreSQLTestContainer.asOwner(database), "dev,prod");
        NativeOrganization.seed(database);
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(database))) {
            jdbc(connection).update("INSERT INTO account(id, display_name) VALUES (?, 'Reader')", OWNER);
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to seed the export fence database", e);
        }
        return database;
    }

    @Test
    void shouldRefuseADirectCallOfTheRuleThatExpiresExports() throws SQLException {
        try (Connection connection = connect(PostgreSQLTestContainer.asApplication(INSTALLED))) {
            assertThatThrownBy(() -> jdbc(connection)
                            .queryForObject(
                                    "SELECT public.person_row_sweep('EXPORT_SOURCES_CHANGED', ?, NULL, NULL)",
                                    Integer.class,
                                    OWNER))
                    .isInstanceOf(DataAccessException.class)
                    .rootCause()
                    .hasMessageContaining("runs only from the triggers of its sources");
        }
    }

    @Test
    void shouldInsertAReadyExportOnlyUnderItsOwnersFence() throws SQLException {
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(INSTALLED))) {
            var owner = jdbc(connection);
            assertThatThrownBy(() -> owner.update(
                            "INSERT INTO account_export(account_id, status, expires_at, payload)"
                                    + " VALUES (?, 'READY', now() + interval '1 day', '\\x01')",
                            OWNER))
                    .isInstanceOf(DataAccessException.class)
                    .rootCause()
                    .hasMessageContaining("published only under its owner's export fence");

            Long fenced = owner.queryForObject(
                    ReadyExportFence.CTE
                            + "INSERT INTO account_export(account_id, status, expires_at, payload)"
                            + " SELECT ?, 'READY', now() + interval '1 day', '\\x01' FROM fence RETURNING id",
                    Long.class,
                    OWNER,
                    OWNER);
            assertThat(owner.queryForObject("SELECT status FROM account_export WHERE id = ?", String.class, fenced))
                    .isEqualTo("READY");
        }
    }

    /**
     * Two transactions delete captured versions of two owners in opposite orders. Each locks the ready exports in id order
     * after its source writes.
     */
    @Test
    void shouldExpireTheExportsOfTwoOwnersFromCrossedTransactionsWithoutADeadlock() throws Exception {
        long first = 979411;
        long second = 979412;
        UUID[] firstVersions = {UUID.randomUUID(), UUID.randomUUID()};
        UUID[] secondVersions = {UUID.randomUUID(), UUID.randomUUID()};
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(INSTALLED))) {
            var owner = jdbc(connection);
            owner.update("""
                    INSERT INTO workspace (id, account_login, account_type, display_name, slug, status)
                    VALUES (979410, 'crossed-org', 'ORG', 'Crossed', 'crossed-org', 'ACTIVE')
                    """);
            seedOwner(owner, first, firstVersions);
            seedOwner(owner, second, secondVersions);
        }
        try (Connection one = connect(PostgreSQLTestContainer.asOwner(INSTALLED));
                Connection two = connect(PostgreSQLTestContainer.asOwner(INSTALLED))) {
            one.setAutoCommit(false);
            two.setAutoCommit(false);
            var oneJdbc = jdbc(one);
            var twoJdbc = jdbc(two);
            Integer twoPid = twoJdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);

            erase(oneJdbc, firstVersions[0]);
            var crossed = CompletableFuture.runAsync(() -> {
                erase(twoJdbc, secondVersions[0]);
                erase(twoJdbc, firstVersions[1]);
                try {
                    two.commit();
                } catch (SQLException e) {
                    throw new IllegalStateException(e);
                }
            });
            try (Connection observer = connect(PostgreSQLTestContainer.asOwner(INSTALLED))) {
                Awaitility.await()
                        .atMost(Duration.ofSeconds(10))
                        .until(() -> crossed.isDone()
                                || Boolean.TRUE.equals(jdbc(observer)
                                        .queryForObject(
                                                "SELECT EXISTS (SELECT FROM pg_locks WHERE pid = ? AND NOT granted)",
                                                Boolean.class,
                                                twoPid)));
            }
            erase(oneJdbc, secondVersions[1]);
            one.commit();
            crossed.get(10, TimeUnit.SECONDS);
        }
        try (Connection connection = connect(PostgreSQLTestContainer.asOwner(INSTALLED))) {
            assertThat(jdbc(connection)
                            .queryForList(
                                    "SELECT status FROM account_export WHERE account_id IN (?, ?)",
                                    String.class,
                                    first,
                                    second))
                    .hasSize(2)
                    .containsOnly("EXPIRED");
        }
    }

    private static void seedOwner(JdbcTemplate owner, long account, UUID[] versions) {
        owner.update("INSERT INTO account(id, display_name) VALUES (?, 'Crossed owner')", account);
        for (UUID version : versions) {
            long work = Objects.requireNonNull(owner.queryForObject(
                    "INSERT INTO captured_work (id, workspace_id, kind, source_key, created_at)"
                            + " SELECT COALESCE(max(id), 0) + 1, 979410, 'design.board', gen_random_uuid(), now()"
                            + " FROM captured_work RETURNING id",
                    Long.class));
            owner.update(
                    "INSERT INTO captured_version (id, workspace_id, account_id, work_id, sequence_number, request_key,"
                            + " content, content_sha256, normalizer_id, normalizer_version, extent, captured_at, expires_at)"
                            + " VALUES (?, 979410, ?, ?, 1, gen_random_uuid(), '\\x01', repeat('0', 64),"
                            + " 'figma-selection', 1, 'WHOLE_PAGE', now(), now() + interval '90 days')",
                    version,
                    account,
                    work);
        }
        owner.queryForObject(
                ReadyExportFence.CTE
                        + "INSERT INTO account_export(account_id, status, expires_at, payload)"
                        + " SELECT ?, 'READY', now() + interval '1 day', '\\x01' FROM fence RETURNING id",
                Long.class,
                account,
                account);
    }

    private static void erase(JdbcTemplate session, UUID version) {
        session.update("DELETE FROM captured_version WHERE id = ?", version);
    }

    private static Connection connect(TestDatabase database) throws SQLException {
        return DriverManager.getConnection(
                NativeOrganization.jdbcUrl(database), database.username(), database.password());
    }

    private static JdbcTemplate jdbc(Connection connection) {
        return new JdbcTemplate(new SingleConnectionDataSource(connection, true));
    }
}
