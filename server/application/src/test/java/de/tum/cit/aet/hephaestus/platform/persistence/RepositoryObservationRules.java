package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.NativeOrganization;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What an answer about a repository changes, in the tables of each tool. The statements have GitHub's words, and
 * {@link Tool#sql} gives them GitLab's.
 */
@TestInstance(Lifecycle.PER_CLASS)
abstract class RepositoryObservationRules {
    enum Tool {
        GITHUB,
        GITLAB;

        String sql(String gitHub) {
            if (this == GITHUB) return gitHub;
            return gitHub.replace("github.store_repository_observation", "gitlab.store_project_observation")
                    .replace("github.connected_repository", "gitlab.connected_project")
                    .replace("github.repository_proof", "gitlab.project_proof")
                    .replace("github.repository", "gitlab.project")
                    .replace("name_with_owner", "path_with_namespace")
                    .replace("html_url", "web_url")
                    .replace("is_private, is_archived, is_disabled", "archived")
                    .replace("false, false, false", "false")
                    .replace(" AND NOT r.is_private", "")
                    .replace("'GITHUB'", "'GITLAB'")
                    .replace("https://github.com", "https://gitlab.com");
        }
    }

    private final Tool tool;
    /** The owner of the schema arranges the rows and reads the result. */
    final JdbcTemplate jdbc;

    /** The application. Its policies need the workspace that {@link #inWorkspace} binds. */
    final JdbcTemplate app;

    private final TransactionTemplate transactions;

    RepositoryObservationRules(Tool tool) {
        this.tool = tool;
        var db = PostgreSQLTestContainer.createApplicationDatabase(
                "observations_" + tool.name().toLowerCase(Locale.ROOT));
        NativeOrganization.seed(PostgreSQLTestContainer.asOwner(db));
        var source = new DriverManagerDataSource(NativeOrganization.jdbcUrl(db), db.username(), db.password());
        app = new JdbcTemplate(source);
        var owner = PostgreSQLTestContainer.asOwner(db);
        jdbc = new JdbcTemplate(
                new DriverManagerDataSource(NativeOrganization.jdbcUrl(owner), owner.username(), owner.password()));
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
    }

    @BeforeAll
    void createFixtures() {
        jdbc.execute(tool.sql("""
                INSERT INTO integration_server(type, server_url)
                VALUES ('GITHUB','https://github.com'), ('GITHUB','https://other.example.test') ON CONFLICT DO NOTHING;
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (979601, 'observation-a', 'Observation A', 'test', 'ORG', 'ACTIVE'),
                       (979602, 'observation-b', 'Observation B', 'test', 'ORG', 'ACTIVE'),
                       (979603, 'observation-c', 'Observation C', 'test', 'ORG', 'ACTIVE');
                """));
        connect(979601, "ACTIVE", tool.sql("https://github.com"));
        connect(979602, "ACTIVE", tool.sql("https://github.com"));
        connect(979603, "DISCONNECTED", "https://other.example.test");
    }

    /** The connection has the id of its workspace. */
    private void connect(long id, String state, String server) {
        boolean gitLab = tool == Tool.GITLAB;
        jdbc.update(
                """
                INSERT INTO connection(id, workspace_id, kind, credentials_associated_data, state, server_url, origin,
                    gitlab_group_id, config, server_id)
                SELECT ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), id FROM integration_server
                WHERE type = ? AND server_url = ?
                """,
                id,
                id,
                tool.name(),
                Long.toString(id),
                state,
                server,
                server,
                gitLab ? id : null,
                gitLab ? "{\"mode\":\"GITLAB\"}" : "{\"mode\":\"GITHUB_PAT\"}",
                tool.name(),
                server);
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
            PUBLIC, true, PUBLIC, PUBLIC, PUBLIC, true
            PUBLIC, true, CLOSED, PUBLIC, CLOSED, true
            PUBLIC, true, UNAVAILABLE, PUBLIC, UNAVAILABLE, true
            PUBLIC, true, UNMONITORED, PUBLIC, UNMONITORED, true
            PUBLIC, false, PUBLIC, CLOSED, PUBLIC, false
            PUBLIC, false, CLOSED, CLOSED, CLOSED, false
            PUBLIC, false, UNAVAILABLE, CLOSED, UNAVAILABLE, false
            PUBLIC, false, UNMONITORED, CLOSED, UNMONITORED, false
            PRIVATE, true, PUBLIC, CLOSED, CLOSED, true
            PRIVATE, true, CLOSED, CLOSED, CLOSED, true
            PRIVATE, true, UNAVAILABLE, CLOSED, UNAVAILABLE, true
            PRIVATE, true, UNMONITORED, CLOSED, UNMONITORED, true
            PRIVATE, false, PUBLIC, CLOSED, CLOSED, false
            PRIVATE, false, CLOSED, CLOSED, CLOSED, false
            PRIVATE, false, UNAVAILABLE, CLOSED, UNAVAILABLE, false
            PRIVATE, false, UNMONITORED, CLOSED, UNMONITORED, false
            NOT_FOUND, true, PUBLIC, UNAVAILABLE, PUBLIC, false
            NOT_FOUND, true, CLOSED, UNAVAILABLE, CLOSED, false
            NOT_FOUND, true, UNAVAILABLE, UNAVAILABLE, UNAVAILABLE, false
            NOT_FOUND, true, UNMONITORED, UNAVAILABLE, UNMONITORED, false
            NOT_FOUND, false, PUBLIC, UNAVAILABLE, PUBLIC, false
            NOT_FOUND, false, CLOSED, UNAVAILABLE, CLOSED, false
            NOT_FOUND, false, UNAVAILABLE, UNAVAILABLE, UNAVAILABLE, false
            NOT_FOUND, false, UNMONITORED, UNAVAILABLE, UNMONITORED, false
            METADATA, true, PUBLIC, CLOSED, PUBLIC, true
            METADATA, true, CLOSED, CLOSED, CLOSED, true
            METADATA, true, UNAVAILABLE, CLOSED, UNAVAILABLE, true
            METADATA, true, UNMONITORED, CLOSED, UNMONITORED, true
            METADATA, false, PUBLIC, CLOSED, PUBLIC, false
            METADATA, false, CLOSED, CLOSED, CLOSED, false
            METADATA, false, UNAVAILABLE, CLOSED, UNAVAILABLE, false
            METADATA, false, UNMONITORED, CLOSED, UNMONITORED, false
            """)
    void appliesStateTable(
            String observation, boolean current, String beforeB, String afterA, String afterB, boolean writeMetadata) {
        resetState(beforeB);

        jdbc.queryForObject(
                tool.sql("""
                SELECT github.store_repository_observation(
                    979601, 979601, id, 979619, 979621, ?, '2021-01-01'::timestamptz, ?, ?,
                    '{"name_with_owner":"test/new","name":"new","html_url":"https://github.com/test/new",
                      "default_branch":"release"}',
                    true, (SELECT repository_access_changed_at FROM connection WHERE id = 979601), false)
                FROM integration_server WHERE type = 'GITHUB' AND server_url = 'https://github.com'
                """),
                Long.class,
                current ? 4L : 3L,
                observation,
                switch (observation) {
                    case "PUBLIC", "PRIVATE" -> observation;
                    default -> null;
                });

        if (observation.equals("PRIVATE")) {
            assertThat(jdbc.queryForObject(
                            tool.sql("SELECT proof_generation FROM github.connected_repository WHERE id = 979621"),
                            Long.class))
                    .isEqualTo(5L);
        }
        assertThat(accessState(979621)).isEqualTo(afterA);
        assertThat(accessState(979622)).isEqualTo(afterB);
        assertThat(jdbc.queryForObject(tool.sql("""
                SELECT public_observation_at IS NOT NULL OR repository_visibility_confirmed_at IS NOT NULL
                FROM github.connected_repository WHERE id = 979621
                """), Boolean.class))
                .isEqualTo(current && observation.equals("PUBLIC"));
        assertThat(jdbc.queryForObject(
                        tool.sql("SELECT name_with_owner FROM github.repository WHERE id = 979611"), String.class))
                .isEqualTo(writeMetadata ? "test/new" : "test/old");
        assertThat(jdbc.queryForObject(
                        tool.sql("SELECT default_branch FROM github.repository WHERE id = 979611"), String.class))
                .isEqualTo(writeMetadata ? "release" : "main");
    }

    @Test
    void deletionEndsPublicAndRestrictedAccessOnce() {
        resetState("PUBLIC");
        jdbc.update(tool.sql("""
            UPDATE github.connected_repository SET visibility_class='RESTRICTED', proof_state='PROVEN',
                proof_reason='READERS_LISTED', readers_synced_at=now(), proof_connection_id=979601,
                proof_access_generation=(SELECT repository_access_generation FROM connection WHERE id=979601)
            WHERE id=979621
            """));
        jdbc.update(tool.sql("DELETE FROM github.repository WHERE id=979611"));

        assertThat(jdbc.queryForList(tool.sql("""
            SELECT proof_generation FROM github.connected_repository WHERE id IN (979621,979622)
                AND public_observation_at IS NULL AND visibility_class='UNPROVEN'
                AND proof_state='PENDING' ORDER BY id
            """), Long.class)).containsExactly(5L, 1L);
    }

    /** One workspace reads the repository, and the answer is about the repository of all. */
    @Test
    void aBoundTransactionStillEndsTheAccessOfEveryWorkspace() {
        resetState("PUBLIC");
        inWorkspace(979601, () -> app.queryForObject(tool.sql("""
                SELECT github.store_repository_observation(
                    979601, 979601, id, 979619, 979621, 4, '2021-01-01'::timestamptz, 'PRIVATE', 'PRIVATE', NULL,
                    true, (SELECT repository_access_changed_at FROM connection WHERE id = 979601), false)
                FROM integration_server WHERE type = 'GITHUB' AND server_url = 'https://github.com'
                """), Long.class));
        assertThat(jdbc.queryForObject(tool.sql("""
                SELECT public_observation_at IS NULL FROM github.connected_repository WHERE id = 979622
                """), Boolean.class)).isTrue();

        resetState("PUBLIC");
        inWorkspace(979601, () -> app.update(tool.sql("DELETE FROM github.repository WHERE id = 979611")));
        assertThat(jdbc.queryForObject(tool.sql("""
                SELECT public_observation_at IS NULL AND proof_generation > 0
                FROM github.connected_repository WHERE id = 979622
                """), Boolean.class)).isTrue();
    }

    @Test
    void aBoundTransactionStillMovesTheOlderCopyOfThePathInEveryWorkspace() {
        resetState("PUBLIC");
        inWorkspace(979601, () -> app.queryForObject(tool.sql("""
                SELECT github.store_repository_observation(
                    979601, 979601, id, 979620, NULL, -1, '2021-01-01'::timestamptz, 'PRIVATE', 'PRIVATE',
                    '{"name_with_owner":"test/old","name":"old","html_url":"https://github.com/test/old"}',
                    true, (SELECT repository_access_changed_at FROM connection WHERE id = 979601), false)
                FROM integration_server WHERE type = 'GITHUB' AND server_url = 'https://github.com'
                """), Long.class));
        assertThat(jdbc.queryForList(tool.sql("""
                SELECT name_with_owner FROM github.connected_repository WHERE id IN (979621, 979622) ORDER BY id
                """), String.class))
                .containsExactly("test/old~979619", "test/old~979619");
    }

    void inWorkspace(long workspace, Runnable work) {
        transactions.executeWithoutResult(_ -> {
            app.queryForObject(
                    "SELECT set_config('hephaestus.owner_workspace', ?, true)", String.class, Long.toString(workspace));
            work.run();
        });
    }

    @Test
    void olderPrivateReadCannotRestoreMetadataWrittenByAnotherWorkspace() {
        resetState("PUBLIC");
        var rename = jdbc.queryForObject(tool.sql("""
                SELECT github.store_repository_observation(
                    979602, 979602, id, 979619, 979622, 0, '2022-01-01'::timestamptz, 'METADATA', NULL,
                    '{"name_with_owner":"test/renamed","name":"renamed","html_url":"https://github.com/test/renamed"}',
                    true, (SELECT repository_access_changed_at FROM connection WHERE id = 979602), false)
                FROM integration_server WHERE type = 'GITHUB' AND server_url = 'https://github.com'
                """), Long.class);
        assertThat(rename).isEqualTo(979611L);
        var old = jdbc.queryForObject(tool.sql("""
                SELECT github.store_repository_observation(
                    979601, 979601, id, 979619, 979621, 4, '2021-01-01'::timestamptz, 'PRIVATE', 'PRIVATE',
                    '{"name_with_owner":"test/old","name":"old","html_url":"https://github.com/test/old"}',
                    true, (SELECT repository_access_changed_at FROM connection WHERE id = 979601), false)
                FROM integration_server WHERE type = 'GITHUB' AND server_url = 'https://github.com'
                """), Long.class);
        assertThat(old).isEqualTo(-1L);
        assertThat(accessState(979621)).isEqualTo("CLOSED");
        assertThat(accessState(979622)).isEqualTo("CLOSED");
        assertThat(jdbc.queryForObject(
                        tool.sql("SELECT name_with_owner FROM github.repository WHERE id = 979611"), String.class))
                .isEqualTo("test/renamed");
    }

    /** The provider shows one repository at a path. An answer that is older than the copy there proves nothing. */
    @ParameterizedTest
    @CsvSource({"2021-01-01, 979620, test/old~979619", "2019-01-01, 979619, test/old"})
    void aRepositoryTakesThePathFromTheOlderCopyOfAnotherOne(String readAt, long holder, String oldPath) {
        resetState("UNMONITORED");
        // The ended connection on another server has the same native ID.
        jdbc.execute(tool.sql("""
            INSERT INTO github.connected_repository(id, workspace_id,connection_id,server_id, generated_paths, name_with_owner, native_id)
            VALUES (979623,979603,979603,
                    (SELECT id FROM integration_server WHERE type = 'GITHUB' AND server_url = 'https://other.example.test'),
                    '{}', 'other/provider', 979619);
            """));
        // An admin of another workspace added the new repository, so its monitor is at the path before
        // its first sync.
        jdbc.execute(tool.sql("""
            INSERT INTO github.connected_repository(id, workspace_id,connection_id,server_id, generated_paths, name_with_owner, native_id)
            VALUES (979624,979602,979602,
                    (SELECT id FROM integration_server WHERE type = 'GITHUB' AND server_url = 'https://github.com'),
                    '{}', 'test/old', 979620);
            """));
        jdbc.queryForObject(tool.sql("""
                SELECT github.store_repository_observation(
                    979601, 979601, id, 979620, NULL, -1, CAST(? AS timestamptz), 'PRIVATE', 'PRIVATE',
                    '{"name_with_owner":"test/old","name":"old","html_url":"https://github.com/test/old"}',
                    true, (SELECT repository_access_changed_at FROM connection WHERE id = 979601), false)
                FROM integration_server WHERE type = 'GITHUB' AND server_url = 'https://github.com'
                """), Long.class, readAt);

        assertThat(jdbc.queryForObject(
                        tool.sql("SELECT name_with_owner FROM github.repository WHERE id = 979611"), String.class))
                .isEqualTo(oldPath);
        assertThat(jdbc.queryForList(
                        tool.sql("SELECT native_id FROM github.repository WHERE name_with_owner = 'test/old'"),
                        Long.class))
                .containsExactly(holder);
        assertThat(jdbc.queryForList(
                        tool.sql(
                                "SELECT name_with_owner FROM github.connected_repository WHERE id BETWEEN 979621 AND 979624 ORDER BY id"),
                        String.class))
                .containsExactly(oldPath, "other/provider", "test/old");
    }

    /** An event of a repository without a copy stores none, so the path would stay without a repository. */
    @Test
    void anEventOfAnUnknownRepositoryLeavesThePathToTheOlderCopy() {
        resetState("UNMONITORED");

        var stored = jdbc.queryForObject(tool.sql("""
                SELECT github.store_repository_observation(
                    0, NULL, id, 979620, NULL, -1, '2021-01-01'::timestamptz, 'METADATA', NULL,
                    '{"name_with_owner":"test/old","name":"old","html_url":"https://github.com/test/old"}',
                    false, NULL, false)
                FROM integration_server WHERE type = 'GITHUB' AND server_url = 'https://github.com'
                """), Long.class);

        assertThat(stored).isEqualTo(-1L);
        assertThat(jdbc.queryForList(
                        tool.sql("SELECT native_id FROM github.repository WHERE name_with_owner = 'test/old'"),
                        Long.class))
                .containsExactly(979619L);
        assertThat(jdbc.queryForObject(
                        tool.sql("SELECT name_with_owner FROM github.connected_repository WHERE id = 979621"),
                        String.class))
                .isEqualTo("test/old");
    }

    @ParameterizedTest
    @CsvSource({"false, false", "false, true", "true, false"})
    void queuedPrivateSnapshotPreservesScopedLoss(boolean receivedAfterLoss, boolean recapturedGeneration) {
        resetState("PUBLIC");
        var beforeLoss = databaseTime();
        jdbc.queryForObject(tool.sql("""
                SELECT github.store_repository_observation(
                    979601, 979601, id, 979619, 979621, 4, CAST(? AS timestamptz), 'NOT_FOUND', NULL, NULL,
                    true, (SELECT repository_access_changed_at FROM connection WHERE id = 979601), false)
                FROM integration_server WHERE type = 'GITHUB' AND server_url = 'https://github.com'
                """), Long.class, beforeLoss.toString());
        var loss = jdbc.queryForMap(tool.sql("""
                SELECT unavailable_since, unavailable_retry_at FROM github.connected_repository WHERE id = 979621
                """));
        var receivedAt = receivedAfterLoss ? databaseTime() : beforeLoss;

        var result = jdbc.queryForObject(
                tool.sql("""
                SELECT github.store_repository_observation(
                    979601, 979601, id, 979619, CAST(? AS bigint), ?, CAST(? AS timestamptz), 'PRIVATE', 'PRIVATE',
                    '{"name_with_owner":"test/new","name":"new","html_url":"https://github.com/test/new"}',
                    true, (SELECT repository_access_changed_at FROM connection WHERE id = 979601), false)
                FROM integration_server WHERE type = 'GITHUB' AND server_url = 'https://github.com'
                """),
                Long.class,
                recapturedGeneration ? 979621L : null,
                recapturedGeneration ? 5L : -1L,
                receivedAt.toString());

        assertThat(result).isEqualTo(receivedAfterLoss ? 979611L : -1L);
        assertThat(accessState(979621)).isEqualTo("UNAVAILABLE");
        assertThat(accessState(979622)).isEqualTo("CLOSED");
        assertThat(jdbc.queryForMap(tool.sql("""
                SELECT unavailable_since, unavailable_retry_at FROM github.connected_repository WHERE id = 979621
                """))).isEqualTo(loss);
        assertThat(jdbc.queryForObject(
                        tool.sql("SELECT name_with_owner FROM github.repository WHERE id = 979611"), String.class))
                .isEqualTo(receivedAfterLoss ? "test/new" : "test/old");
    }

    /** A queued event carries only the time of its receipt. A change of the access ends the events before it. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void storesTheMetadataOfAQueuedEventOnlyIfItCameAfterTheLastChangeOfTheAccess(boolean receivedAfterChange) {
        resetState("UNMONITORED");
        var beforeChange = databaseTime();
        jdbc.update(tool.sql(
                "UPDATE connection SET problems = '{\"CREDENTIAL_REFUSED\":{\"revision\":1}}' WHERE id = 979601"));
        jdbc.update(tool.sql("UPDATE connection SET problems = '{}' WHERE id = 979601"));
        var receivedAt = receivedAfterChange ? databaseTime() : beforeChange;

        jdbc.queryForObject(tool.sql("""
                SELECT github.store_repository_observation(
                    979601, 979601, id, 979619, NULL, -1, CAST(? AS timestamptz), 'METADATA', NULL,
                    '{"name_with_owner":"test/new","name":"new","html_url":"https://github.com/test/new"}', false,
                    (SELECT repository_access_changed_at FROM connection WHERE id = 979601), false)
                FROM integration_server WHERE type = 'GITHUB' AND server_url = 'https://github.com'
                """), Long.class, receivedAt.toString());

        assertThat(jdbc.queryForObject(
                        tool.sql("SELECT name_with_owner FROM github.repository WHERE id = 979611"), String.class))
                .isEqualTo(receivedAfterChange ? "test/new" : "test/old");
    }

    private Instant databaseTime() {
        return Objects.requireNonNull(jdbc.queryForObject(
                tool.sql("SELECT clock_timestamp()"),
                (row, number) -> row.getTimestamp(1).toInstant()));
    }

    void resetState(String beforeB) {
        jdbc.execute(tool.sql("""
                DELETE FROM github.connected_repository WHERE workspace_id IN (979601, 979602, 979603);
                DELETE FROM github.repository WHERE native_id IN (979619, 979620);
                INSERT INTO github.repository(id, server_id, native_id, name, name_with_owner, html_url,
                    is_private, is_archived, is_disabled, visibility, metadata_observed_at, default_branch)
                SELECT 979611, id, 979619, 'old', 'test/old', 'https://github.com/test/old',
                    false, false, false, 'PUBLIC', '2020-01-01', 'main' FROM integration_server
                WHERE type = 'GITHUB' AND server_url = 'https://github.com';
                INSERT INTO github.connected_repository(id, workspace_id,connection_id,server_id, generated_paths, name_with_owner,
                    native_id, proof_generation, proof_generation_at)
                VALUES (979621,979601,979601,
                        (SELECT id FROM integration_server WHERE type = 'GITHUB' AND server_url = 'https://github.com'),
                        '{}', 'test/old', 979619, 4, '2020-01-01');
                """));
        if (!beforeB.equals("UNMONITORED")) {
            jdbc.update(tool.sql("""
                    INSERT INTO github.connected_repository(id, workspace_id,connection_id,server_id, generated_paths, name_with_owner,
                        native_id, repository_visibility_confirmed_at, public_observation_at, unavailable_since,
                        proof_generation_at, proof_connection_id, proof_access_generation)
                    VALUES (979622,979602,979602,
                        (SELECT id FROM integration_server WHERE type = 'GITHUB' AND server_url = 'https://github.com'),
                        '{}', 'test/old', 979619,
                            CASE WHEN ? = 'PUBLIC' THEN statement_timestamp() END,
                            CASE WHEN ? = 'PUBLIC' THEN statement_timestamp() END,
                            CASE WHEN ? = 'UNAVAILABLE' THEN statement_timestamp() END, '2020-01-01', 979602,
                            (SELECT repository_access_generation FROM connection WHERE id = 979602))
                    """), beforeB, beforeB, beforeB);
        }
    }

    private String accessState(long monitor) {
        return jdbc.queryForList(tool.sql("""
                SELECT CASE
                    WHEN m.unavailable_since IS NOT NULL THEN 'UNAVAILABLE'
                    WHEN proof.repository_visibility_confirmed_at = proof.public_observation_at AND r.visibility = 'PUBLIC'
                         AND NOT r.is_private THEN 'PUBLIC'
                    ELSE 'CLOSED'
                END
                FROM github.connected_repository AS m JOIN github.repository AS r ON r.id = 979611
                JOIN github.repository_proof AS proof ON proof.monitor_id = m.id
                WHERE m.id = ?
                """), String.class, monitor).stream()
                .findFirst()
                .orElse("UNMONITORED");
    }
}
