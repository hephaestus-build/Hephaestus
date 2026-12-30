package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

@Tag("database")
class RepositoryObservationStoreDatabaseTest {
    private static JdbcTemplate jdbc;

    @BeforeAll
    static void createFixtures() {
        var db = PostgreSQLTestContainer.createApplicationDatabase("repository_observations");
        jdbc = new JdbcTemplate(new DriverManagerDataSource(db.jdbcUrl(), db.username(), db.password()));
        jdbc.execute("""
                INSERT INTO identity_provider(type, server_url)
                VALUES ('GITLAB','https://other.example.test') ON CONFLICT DO NOTHING;
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (979601, 'observation-a', 'Observation A', 'test', 'ORG', 'ACTIVE'),
                       (979602, 'observation-b', 'Observation B', 'test', 'ORG', 'ACTIVE'),
                       (979603, 'observation-c', 'Observation C', 'test', 'ORG', 'ACTIVE');
                INSERT INTO connection(id, workspace_id, kind, credentials_associated_data, state, server_url, origin, gitlab_group_id, config)
                VALUES (979601, 979601, 'GITLAB', '979601', 'ACTIVE',
                        'https://gitlab.com', 'https://gitlab.com', 979601, '{"mode":"GITLAB"}'),
                       (979602, 979602, 'GITLAB', '979602', 'ACTIVE',
                        'https://gitlab.com', 'https://gitlab.com', 979602, '{"mode":"GITLAB"}'),
                       (979603,979603,'GITLAB','979603','DISCONNECTED',
                        'https://other.example.test','https://other.example.test',979603,'{"mode":"GITLAB"}');
                """);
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
                """
                SELECT public.store_repository_observation(
                    979601, 979601, id, 979619, 979621, ?, '2021-01-01'::timestamptz, ?, ?,
                    '{"name_with_owner":"test/new","name":"new","html_url":"https://gitlab.com/test/new",
                      "default_branch":"release"}',
                    true, (SELECT repository_access_changed_at FROM connection WHERE id = 979601), false)
                FROM identity_provider WHERE type = 'GITLAB' AND server_url = 'https://gitlab.com'
                """,
                Long.class,
                current ? 4L : 3L,
                observation,
                switch (observation) {
                    case "PUBLIC", "PRIVATE" -> observation;
                    default -> null;
                });

        if (observation.equals("PRIVATE")) {
            assertThat(jdbc.queryForObject(
                            "SELECT proof_generation FROM repository_to_monitor WHERE id = 979621", Long.class))
                    .isEqualTo(5L);
        }
        assertThat(accessState(979621)).isEqualTo(afterA);
        assertThat(accessState(979622)).isEqualTo(afterB);
        assertThat(jdbc.queryForObject("""
                SELECT public_observation_at IS NOT NULL OR repository_visibility_confirmed_at IS NOT NULL
                FROM repository_to_monitor WHERE id = 979621
                """, Boolean.class)).isEqualTo(current && observation.equals("PUBLIC"));
        assertThat(jdbc.queryForObject("SELECT name_with_owner FROM repository WHERE id = 979611", String.class))
                .isEqualTo(writeMetadata ? "test/new" : "test/old");
        assertThat(jdbc.queryForObject("SELECT default_branch FROM repository WHERE id = 979611", String.class))
                .isEqualTo(writeMetadata ? "release" : "main");
    }

    @Test
    void deletionEndsPublicAndRestrictedAccessOnce() {
        resetState("PUBLIC");
        jdbc.update("""
            UPDATE repository_to_monitor SET visibility_class='RESTRICTED', proof_state='PROVEN',
                proof_reason='READERS_LISTED', readers_synced_at=now(), proof_connection_id=979601,
                proof_access_generation=(SELECT repository_access_generation FROM connection WHERE id=979601)
            WHERE id=979621
            """);
        jdbc.update("DELETE FROM repository WHERE id=979611");

        assertThat(jdbc.queryForList("""
            SELECT proof_generation FROM repository_to_monitor WHERE id IN (979621,979622)
                AND public_observation_at IS NULL AND visibility_class='UNPROVEN'
                AND proof_state='PENDING' ORDER BY id
            """, Long.class)).containsExactly(5L, 1L);
    }

    @Test
    void olderPrivateReadCannotRestoreMetadataWrittenByAnotherWorkspace() {
        resetState("PUBLIC");
        var rename = jdbc.queryForObject("""
                SELECT public.store_repository_observation(
                    979602, 979602, id, 979619, 979622, 0, '2022-01-01'::timestamptz, 'METADATA', NULL,
                    '{"name_with_owner":"test/renamed","name":"renamed","html_url":"https://gitlab.com/test/renamed"}',
                    true, (SELECT repository_access_changed_at FROM connection WHERE id = 979602), false)
                FROM identity_provider WHERE type = 'GITLAB' AND server_url = 'https://gitlab.com'
                """, Long.class);
        assertThat(rename).isEqualTo(979611L);
        var old = jdbc.queryForObject("""
                SELECT public.store_repository_observation(
                    979601, 979601, id, 979619, 979621, 4, '2021-01-01'::timestamptz, 'PRIVATE', 'PRIVATE',
                    '{"name_with_owner":"test/old","name":"old","html_url":"https://gitlab.com/test/old"}',
                    true, (SELECT repository_access_changed_at FROM connection WHERE id = 979601), false)
                FROM identity_provider WHERE type = 'GITLAB' AND server_url = 'https://gitlab.com'
                """, Long.class);
        assertThat(old).isEqualTo(-1L);
        assertThat(accessState(979621)).isEqualTo("CLOSED");
        assertThat(accessState(979622)).isEqualTo("CLOSED");
        assertThat(jdbc.queryForObject("SELECT name_with_owner FROM repository WHERE id = 979611", String.class))
                .isEqualTo("test/renamed");
    }

    /** The provider shows one repository at a path. An answer that is older than the copy there proves nothing. */
    @ParameterizedTest
    @CsvSource({"2021-01-01, 979620, test/old~979619", "2019-01-01, 979619, test/old"})
    void aRepositoryTakesThePathFromTheOlderCopyOfAnotherOne(String readAt, long holder, String oldPath) {
        resetState("UNMONITORED");
        // The ended connection on another server has the same native ID.
        jdbc.execute("""
            INSERT INTO repository_to_monitor(id, workspace_id,connection_id,provider_id, generated_paths, name_with_owner, native_id)
            VALUES (979623,979603,979603,
                    (SELECT id FROM identity_provider WHERE type = 'GITLAB' AND server_url = 'https://other.example.test'),
                    '[]', 'other/provider', 979619);
            """);
        // An admin of another workspace added the new repository, so its monitor is at the path before
        // its first sync.
        jdbc.execute("""
            INSERT INTO repository_to_monitor(id, workspace_id,connection_id,provider_id, generated_paths, name_with_owner, native_id)
            VALUES (979624,979602,979602,
                    (SELECT id FROM identity_provider WHERE type = 'GITLAB' AND server_url = 'https://gitlab.com'),
                    '[]', 'test/old', 979620);
            """);
        jdbc.queryForObject("""
                SELECT public.store_repository_observation(
                    979601, 979601, id, 979620, NULL, -1, CAST(? AS timestamptz), 'PRIVATE', 'PRIVATE',
                    '{"name_with_owner":"test/old","name":"old","html_url":"https://gitlab.com/test/old"}',
                    true, (SELECT repository_access_changed_at FROM connection WHERE id = 979601), false)
                FROM identity_provider WHERE type = 'GITLAB' AND server_url = 'https://gitlab.com'
                """, Long.class, readAt);

        assertThat(jdbc.queryForObject("SELECT name_with_owner FROM repository WHERE id = 979611", String.class))
                .isEqualTo(oldPath);
        assertThat(jdbc.queryForList("SELECT native_id FROM repository WHERE name_with_owner = 'test/old'", Long.class))
                .containsExactly(holder);
        assertThat(jdbc.queryForList(
                        "SELECT name_with_owner FROM repository_to_monitor WHERE id BETWEEN 979621 AND 979624 ORDER BY id",
                        String.class))
                .containsExactly(oldPath, "other/provider", "test/old");
    }

    @Test
    void aPathOfTwoRepositoriesStaysAmbiguousWhenOneOfThemGoes() {
        resetPaths();
        observePath(jdbc, 979619, "test/old", 1);
        observePath(jdbc, 979620, "Test/Old", 1);
        jdbc.update("DELETE FROM repository WHERE native_id = 979620");
        observePath(jdbc, 979619, "test/moved", 2);
        observePath(jdbc, 979619, "TEST/OLD", 3);

        assertThat(paths(979619)).containsExactly("TEST/OLD true", "test/moved false", "test/old true");
    }

    @Test
    void aRepositoryThatLostItsPathIsStillKnownThere() {
        resetPaths();
        observePath(jdbc, 979619, "test/first", 1);
        observePath(jdbc, 979620, "test/first", 2);
        observePath(jdbc, 979619, "test/found", 3);

        assertThat(paths(979619)).containsExactly("test/first true", "test/found false");
        assertThat(paths(979620)).containsExactly("test/first true");
    }

    @Test
    void twoRepositoriesThatTakeAPathAtTheSameTimeSeeEachOther() throws Exception {
        resetPaths();
        var source = Objects.requireNonNull(jdbc.getDataSource());
        // The connection closes first, so that a failure here does not leave the second writer waiting for it.
        try (var threads = Executors.newSingleThreadExecutor();
                var first = source.getConnection()) {
            first.setAutoCommit(false);
            observePath(new JdbcTemplate(new SingleConnectionDataSource(first, true)), 979619, "test/same", 1);
            var second = threads.submit(() -> observePath(jdbc, 979620, "Test/Same", 1));
            await().until(() -> jdbc.queryForObject(
                    "SELECT EXISTS (SELECT FROM pg_locks WHERE locktype = 'advisory' AND NOT granted)", Boolean.class));
            first.commit();
            second.get(10, TimeUnit.SECONDS);
        }

        assertThat(paths(979619)).containsExactly("test/same true");
        assertThat(paths(979620)).containsExactly("Test/Same true");
    }

    @Test
    void anOlderAnswerRecordsNoPath() {
        resetPaths();
        observePath(jdbc, 979619, "test/now", 2);

        assertThat(store(jdbc, 979619, "test/late", 1, false)).isEqualTo(-1L);
        assertThat(paths(979619)).containsExactly("test/now false");
    }

    @Test
    void aRepositoryThatAPersonTakesOverForgetsItsPaths() {
        resetPaths();
        observePath(jdbc, 979619, "test/notes", 1);
        observePath(jdbc, 979620, "test/other", 1);

        assertThat(store(jdbc, 979619, "jo/notes", 2, true)).isPositive();

        assertThat(paths(979619)).isEmpty();
        assertThat(paths(979620)).containsExactly("test/other false");
    }

    /** An event names the new path, but not who owns the repository now. */
    @Test
    void anAnswerWithoutTheOwnerRecordsNoPath() {
        resetPaths();
        observePath(jdbc, 979619, "test/notes", 1);

        assertThat(store(jdbc, 979619, "jo/notes", 2, null)).isPositive();

        assertThat(paths(979619)).containsExactly("test/notes false");
    }

    /** Neither repository is stored or monitored. */
    private static void resetPaths() {
        jdbc.execute("""
                DELETE FROM repository_to_monitor WHERE workspace_id IN (979601, 979602, 979603);
                DELETE FROM repository WHERE native_id IN (979619, 979620);
                """);
    }

    private static void observePath(JdbcTemplate writer, long nativeId, String path, int day) {
        assertThat(store(writer, nativeId, path, day, false)).isPositive();
    }

    private static Long store(
            JdbcTemplate writer, long nativeId, String path, int day, @Nullable Boolean ownedByPerson) {
        return Objects.requireNonNull(writer.queryForObject("""
                SELECT public.store_repository_observation(
                    979601, 979601, id, ?, NULL, -1, '2021-01-01'::timestamptz + ? * interval '1 day', 'PRIVATE', 'PRIVATE',
                    jsonb_build_object('name_with_owner', ?::text, 'name', 'x', 'html_url', 'https://gitlab.com/x',
                        'owned_by_person', ?::boolean),
                    true, '2020-01-01'::timestamptz, false)
                FROM identity_provider WHERE type = 'GITLAB' AND server_url = 'https://gitlab.com'
                """, Long.class, nativeId, day, path, ownedByPerson));
    }

    private static List<@Nullable String> paths(long nativeId) {
        return jdbc.queryForList("""
                SELECT p.path || ' ' || p.ambiguous FROM repository_path p JOIN repository r ON r.id = p.repository_id
                WHERE r.native_id = ? ORDER BY p.path COLLATE "C"
                """, String.class, nativeId);
    }

    /** An event of a repository without a copy stores none, so the path would stay without a repository. */
    @Test
    void anEventOfAnUnknownRepositoryLeavesThePathToTheOlderCopy() {
        resetState("UNMONITORED");

        var stored = jdbc.queryForObject("""
                SELECT public.store_repository_observation(
                    0, NULL, id, 979620, NULL, -1, '2021-01-01'::timestamptz, 'METADATA', NULL,
                    '{"name_with_owner":"test/old","name":"old","html_url":"https://gitlab.com/test/old"}',
                    false, NULL, false)
                FROM identity_provider WHERE type = 'GITLAB' AND server_url = 'https://gitlab.com'
                """, Long.class);

        assertThat(stored).isEqualTo(-1L);
        assertThat(jdbc.queryForList("SELECT native_id FROM repository WHERE name_with_owner = 'test/old'", Long.class))
                .containsExactly(979619L);
        assertThat(jdbc.queryForObject(
                        "SELECT name_with_owner FROM repository_to_monitor WHERE id = 979621", String.class))
                .isEqualTo("test/old");
    }

    @ParameterizedTest
    @CsvSource({"false, false", "false, true", "true, false"})
    void queuedPrivateSnapshotPreservesScopedLoss(boolean receivedAfterLoss, boolean recapturedGeneration) {
        resetState("PUBLIC");
        var beforeLoss = databaseTime();
        jdbc.queryForObject("""
                SELECT public.store_repository_observation(
                    979601, 979601, id, 979619, 979621, 4, CAST(? AS timestamptz), 'NOT_FOUND', NULL, NULL,
                    true, (SELECT repository_access_changed_at FROM connection WHERE id = 979601), false)
                FROM identity_provider WHERE type = 'GITLAB' AND server_url = 'https://gitlab.com'
                """, Long.class, beforeLoss.toString());
        var loss = jdbc.queryForMap("""
                SELECT unavailable_since, unavailable_retry_at FROM repository_to_monitor WHERE id = 979621
                """);
        var receivedAt = receivedAfterLoss ? databaseTime() : beforeLoss;

        var result = jdbc.queryForObject(
                """
                SELECT public.store_repository_observation(
                    979601, 979601, id, 979619, CAST(? AS bigint), ?, CAST(? AS timestamptz), 'PRIVATE', 'PRIVATE',
                    '{"name_with_owner":"test/new","name":"new","html_url":"https://gitlab.com/test/new"}',
                    true, (SELECT repository_access_changed_at FROM connection WHERE id = 979601), false)
                FROM identity_provider WHERE type = 'GITLAB' AND server_url = 'https://gitlab.com'
                """,
                Long.class,
                recapturedGeneration ? 979621L : null,
                recapturedGeneration ? 5L : -1L,
                receivedAt.toString());

        assertThat(result).isEqualTo(receivedAfterLoss ? 979611L : -1L);
        assertThat(accessState(979621)).isEqualTo("UNAVAILABLE");
        assertThat(accessState(979622)).isEqualTo("CLOSED");
        assertThat(jdbc.queryForMap("""
                SELECT unavailable_since, unavailable_retry_at FROM repository_to_monitor WHERE id = 979621
                """)).isEqualTo(loss);
        assertThat(jdbc.queryForObject("SELECT name_with_owner FROM repository WHERE id = 979611", String.class))
                .isEqualTo(receivedAfterLoss ? "test/new" : "test/old");
    }

    /** A queued event carries only the time of its receipt. A change of the access ends the events before it. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void storesTheMetadataOfAQueuedEventOnlyIfItCameAfterTheLastChangeOfTheAccess(boolean receivedAfterChange) {
        resetState("UNMONITORED");
        var beforeChange = databaseTime();
        jdbc.update("UPDATE connection SET problems = '{\"CREDENTIAL_REFUSED\":{\"revision\":1}}' WHERE id = 979601");
        jdbc.update("UPDATE connection SET problems = '{}' WHERE id = 979601");
        var receivedAt = receivedAfterChange ? databaseTime() : beforeChange;

        jdbc.queryForObject("""
                SELECT public.store_repository_observation(
                    979601, 979601, id, 979619, NULL, -1, CAST(? AS timestamptz), 'METADATA', NULL,
                    '{"name_with_owner":"test/new","name":"new","html_url":"https://gitlab.com/test/new"}', false,
                    (SELECT repository_access_changed_at FROM connection WHERE id = 979601), false)
                FROM identity_provider WHERE type = 'GITLAB' AND server_url = 'https://gitlab.com'
                """, Long.class, receivedAt.toString());

        assertThat(jdbc.queryForObject("SELECT name_with_owner FROM repository WHERE id = 979611", String.class))
                .isEqualTo(receivedAfterChange ? "test/new" : "test/old");
    }

    private static Instant databaseTime() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT clock_timestamp()", (row, number) -> row.getTimestamp(1).toInstant()));
    }

    private static void resetState(String beforeB) {
        jdbc.execute("""
                DELETE FROM repository_to_monitor WHERE workspace_id IN (979601, 979602, 979603);
                DELETE FROM repository WHERE native_id IN (979619, 979620);
                INSERT INTO repository(id, provider_id, native_id, name, name_with_owner, html_url,
                    is_private, is_archived, is_disabled, visibility, metadata_observed_at, default_branch)
                SELECT 979611, id, 979619, 'old', 'test/old', 'https://gitlab.com/test/old',
                    false, false, false, 'PUBLIC', '2020-01-01', 'main' FROM identity_provider
                WHERE type = 'GITLAB' AND server_url = 'https://gitlab.com';
                INSERT INTO repository_to_monitor(id, workspace_id,connection_id,provider_id, generated_paths, name_with_owner,
                    native_id, proof_generation, proof_generation_at)
                VALUES (979621,979601,979601,
                        (SELECT id FROM identity_provider WHERE type = 'GITLAB' AND server_url = 'https://gitlab.com'),
                        '[]', 'test/old', 979619, 4, '2020-01-01');
                """);
        if (!beforeB.equals("UNMONITORED")) {
            jdbc.update("""
                    INSERT INTO repository_to_monitor(id, workspace_id,connection_id,provider_id, generated_paths, name_with_owner,
                        native_id, repository_visibility_confirmed_at, public_observation_at, unavailable_since,
                        proof_generation_at, proof_connection_id, proof_access_generation)
                    VALUES (979622,979602,979602,
                        (SELECT id FROM identity_provider WHERE type = 'GITLAB' AND server_url = 'https://gitlab.com'),
                        '[]', 'test/old', 979619,
                            CASE WHEN ? = 'PUBLIC' THEN statement_timestamp() END,
                            CASE WHEN ? = 'PUBLIC' THEN statement_timestamp() END,
                            CASE WHEN ? = 'UNAVAILABLE' THEN statement_timestamp() END, '2020-01-01', 979602,
                            (SELECT repository_access_generation FROM connection WHERE id = 979602))
                    """, beforeB, beforeB, beforeB);
        }
    }

    private String accessState(long monitor) {
        return jdbc.queryForList("""
                SELECT CASE
                    WHEN m.unavailable_since IS NOT NULL THEN 'UNAVAILABLE'
                    WHEN proof.repository_visibility_confirmed_at = proof.public_observation_at AND r.visibility = 'PUBLIC'
                         AND NOT r.is_private THEN 'PUBLIC'
                    ELSE 'CLOSED'
                END
                FROM repository_to_monitor AS m JOIN repository AS r ON r.id = 979611
                JOIN repository_proof AS proof ON proof.monitor_id = m.id
                WHERE m.id = ?
                """, String.class, monitor).stream()
                .findFirst()
                .orElse("UNMONITORED");
    }
}
