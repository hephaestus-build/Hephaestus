package de.tum.cit.aet.hephaestus.core.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

/**
 * An upgrade straight from 1.0.0-rc.18 or earlier ends each digest that such a release queued without a startBy
 * cutoff, as the reaper ends a digest that could not start. A digest with a cutoff, or with a redacted stimulus, stays
 * queued.
 */
@Tag("database")
class StrandedDigestRunMigrationTest {
    private static final String CHANGELOG = "-refactor-end-stranded-digest-runs.xml";
    private static final long WORKSPACE = 979_610;
    private static final long ACCOUNT = 979_611;
    private static final long OTHER_ACCOUNT = 979_612;
    private static final long ERASED_ACCOUNT = 979_613;

    @Test
    void shouldEndADigestQueuedWithoutACutoffAndKeepOneWithACutoffQueued() throws Exception {
        String name = "stranded_digest_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        var owner = PostgreSQLTestContainer.asOwner(database);
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        PracticeMigrationFixture.execute(owner, """
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                VALUES (%1$d, 'w%1$d', 'W%1$d', 'w%1$d', 'ORG', 'ACTIVE');
                INSERT INTO account(id, display_name) VALUES (%2$d, 'Developer'), (%3$d, 'Other developer'),
                    (%4$d, 'Erased developer');
                """.formatted(WORKSPACE, ACCOUNT, OTHER_ACCOUNT, ERASED_ACCOUNT));
        var stranded =
                queueDigest(owner, ACCOUNT, "{\"window\":{\"weekStart\":\"2026-11-16\",\"zone\":\"Europe/Berlin\"}}");
        var current = queueDigest(
                owner,
                OTHER_ACCOUNT,
                "{\"window\":{\"weekStart\":\"2026-11-30\",\"zone\":\"Europe/Berlin\"},"
                        + "\"startBy\":\"2099-12-07T08:00:00Z\"}");
        var redacted =
                queueDigest(owner, ERASED_ACCOUNT, "{\"window\":{\"weekStart\":\"2026-11-16\",\"zone\":\"UTC\"}}");
        PracticeMigrationFixture.execute(
                owner,
                "UPDATE conversation_entry SET redacted_at = now() WHERE turn_id = '%s'".formatted(redacted.turn()));

        try (var connection = DriverManager.getConnection(owner.jdbcUrl(), owner.username(), owner.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);
            assertThatThrownBy(() -> PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG))
                    .hasMessageContaining("restore the database backup taken before the upgrade");
        }

        assertThat(state(owner, stranded))
                .containsExactly("ENDED NOT_STARTED FAILED start_wait_expired "
                        + "Hephaestus could not start. Try again in a moment.");
        assertThat(state(owner, current)).containsExactly("QUEUED null QUEUED null null");
        assertThat(state(owner, redacted))
                .as("the erased-digest cancellation ends a redacted one")
                .containsExactly("QUEUED null QUEUED null null");
    }

    private record Digest(UUID run, UUID turn) {}

    private static Digest queueDigest(TestDatabase database, long account, String payload) {
        var conversation = UUID.randomUUID();
        var digest = new Digest(UUID.randomUUID(), UUID.randomUUID());
        PracticeMigrationFixture.execute(
                database, """
                BEGIN;
                INSERT INTO conversation(id, workspace_id, account_id, created_at, last_activity_at)
                VALUES ('%3$s', %1$d, %2$d, now(), now());
                INSERT INTO agent_run(id, workspace_id, kind, band, concurrency_key, state, attempt, lease_epoch,
                    available_at, created_at)
                VALUES ('%4$s', %1$d, 'DIGEST', 'BACKGROUND', 'conversation:%3$s', 'QUEUED', 0, 0, now(), now());
                INSERT INTO conversation_turn(id, workspace_id, conversation_id, account_id, request_id, status,
                    surface, run_id, created_at)
                VALUES ('%5$s', %1$d, '%3$s', %2$d, 'digest-%5$s', 'QUEUED', 'SYSTEM', '%4$s', now());
                INSERT INTO conversation_entry(id, workspace_id, conversation_id, account_id, seq, kind, surface,
                    text, payload, turn_id, created_at)
                VALUES (gen_random_uuid(), %1$d, '%3$s', %2$d, 1, 'DIGEST', 'SYSTEM', 'Weekly digest',
                    '%6$s', '%5$s', now());
                COMMIT;
                """.formatted(WORKSPACE, account, conversation, digest.run(), digest.turn(), payload));
        return digest;
    }

    private static List<@Nullable String> state(TestDatabase database, Digest digest) {
        return PracticeMigrationFixture.column(database, """
                SELECT r.state || ' ' || COALESCE(r.stop_reason, 'null') || ' ' || t.status || ' '
                       || COALESCE(t.failure_cause, 'null') || ' ' || COALESCE(t.error, 'null')
                  FROM agent_run r JOIN conversation_turn t ON t.run_id = r.id AND t.workspace_id = r.workspace_id
                 WHERE r.id = '%s' AND t.id = '%s'
                """.formatted(digest.run(), digest.turn()));
    }
}
