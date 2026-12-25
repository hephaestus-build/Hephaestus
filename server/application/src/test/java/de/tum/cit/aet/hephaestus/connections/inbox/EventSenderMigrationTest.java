package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.json.JsonMapper;

@Tag("database")
class EventSenderMigrationTest {
    private static final String CHANGELOG = "-connections-event-sender-fields.xml";
    private static final String SEED = "db/cutover-seeds/event-sender-fields.";
    private static final String PROOF = """
            {"Hephaestus-Route-Workspace":"974801","Hephaestus-Route-Origin":"https://gitlab.com",
             "Hephaestus-Route-Group-Id":"42","Hephaestus-Route-Registration":"00000000-0000-0000-0000-000000000001",
             "Hephaestus-Route-Hook":"00000000-0000-0000-0000-000000000002","Hephaestus-Route-Lifecycle":"3"}
            """;

    @Test
    void shouldReplayTheFailedMessageAndEndWaitingEventsByEachResource() throws Exception {
        var owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        var jdbc = jdbc(owner);
        jdbc.execute(file("seed"));
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        jdbc.execute(file("expect"));

        // Exercise the server's own statements on the upgraded rows. The migration database has no application context.
        var events = new NamedParameterJdbcTemplate(jdbc);
        var replay = query("replay", Long.class, long.class, long.class);
        assertThat(events.queryForList(replay, Map.of("workspaceId", 974801L, "id", 974801L, "actor", 1L)))
                .hasSize(1);
        assertThat(jdbc.queryForObject("""
                SELECT convert_from(payload, 'UTF8') FROM provider_event
                WHERE id = 974801 AND state = 'QUEUED' AND replayed_by = 1 AND error_class IS NULL
                """, String.class)).isEqualTo("{\"event\":{\"ts\":\"100.1\"}}");

        var end = query("endAbout", long.class, String.class, String.class, long.class);
        for (var entry : Map.of(
                        "message:D9/100.1",
                        "slack",
                        "issue:1",
                        "github",
                        "repository:2",
                        "github",
                        "document:d",
                        "outline",
                        "collection:c",
                        "outline")
                .entrySet()) {
            var parameters = Map.of(
                    "workspaceId",
                    974801L,
                    "provider",
                    entry.getValue(),
                    "resource",
                    entry.getKey(),
                    "handledEvent",
                    0L);
            assertThat(events.update(end, parameters)).as(entry.getKey()).isOne();
            assertThat(events.update("""
                    UPDATE provider_event SET state = 'QUEUED', payload = '{}'::bytea, ended_at = NULL
                    WHERE workspace_id = :workspaceId AND provider = :provider AND :resource = ANY(about)
                      AND state = 'DONE' AND octet_length(payload) = 0
                    """, parameters)).isOne();
        }
    }

    @Test
    void shouldKeepOnlyCompleteProofAndNeverTurnABadProjectIntoAGroupHook() throws Exception {
        var owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        var jdbc = jdbc(owner);
        jdbc.execute(file("seed"));
        jdbc.update("""
                INSERT INTO provider_event (workspace_id, provider, subject, scope_key, delivery_key, headers,
                                            payload, state, attempt, failures, lease_epoch)
                SELECT 974801, 'gitlab', 'gitlab.?connection.7.issue', '974801:gitlab.?connection.7', name,
                       (CAST(? AS jsonb) - missing) || extra::jsonb, '{}'::bytea, 'QUEUED', 0, 0, 0
                FROM (VALUES ('group', '', '{}'), ('project', '', '{"Hephaestus-Route-Project-Id":"99"}'),
                     ('empty', '', '{"Hephaestus-Route-Project-Id":""}'),
                     ('null', '', '{"Hephaestus-Route-Project-Id":null}'),
                     ('text', '', '{"Hephaestus-Route-Project-Id":"abc"}'),
                     ('overflow', '', '{"Hephaestus-Route-Project-Id":"9223372036854775808"}'),
                     ('short', '', '{"Hephaestus-Route-Hook":"1-1-1-1-1"}'),
                     ('partial', 'Hephaestus-Route-Lifecycle', '{}')) route(name, missing, extra)
                """, PROOF);
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        var mapper = new JsonMapper();
        var rows = jdbc.query("""
                SELECT sender::text FROM provider_event WHERE workspace_id = 974801 AND provider = 'gitlab'
                  AND sender IS NOT NULL ORDER BY delivery_key
                """, (row, index) -> mapper.readValue(row.getString(1), ProviderEvent.Sender.class));
        assertThat(rows).containsExactly(webhook(null), webhook(99L));
    }

    private static ProviderEvent.Webhook webhook(@Nullable Long project) {
        return new ProviderEvent.Webhook(
                "https://gitlab.com", 974801, 7, 42, new UUID(0, 1), new UUID(0, 2), project, 3);
    }

    @Test
    void shouldKeepTheOriginalRowsWhenTheUpgradeRefusesAField() throws Exception {
        var owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        var jdbc = jdbc(owner);
        jdbc.execute(file("seed"));
        for (var entry : Map.of(
                        "Hephaestus-Unknown",
                        "x",
                        "Hephaestus-GitHub-Items",
                        "issue:1,,repository:2",
                        "Hephaestus-Slack-Source-Author",
                        "x".repeat(256))
                .entrySet()) {
            jdbc.update(
                    "UPDATE provider_event SET headers = jsonb_build_object(CAST(? AS text), CAST(? AS text)) WHERE id = 974805",
                    entry.getKey(),
                    entry.getValue());
            assertThatThrownBy(() -> PostgreSQLTestContainer.migrateDatabase(owner, "prod"))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(jdbc.queryForObject(
                            "SELECT headers ->> ? FROM provider_event WHERE id = 974805", String.class, entry.getKey()))
                    .isEqualTo(entry.getValue());
        }
        jdbc.update("UPDATE provider_event SET headers = '{\"X-Foreign\":\"discard\"}' WHERE id = 974805");
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        jdbc.execute(file("expect"));
    }

    @Test
    void shouldAcceptTheSeedAfterTheUpgrade() throws Exception {
        var owner = database();
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        var jdbc = jdbc(owner);
        jdbc.execute(file("seed"));
        jdbc.execute(file("expect"));
        assertThat(jdbc.queryForList("""
                SELECT id FROM provider_event WHERE workspace_id = 974801 AND 'collection:c' = ANY(about)
                """, Long.class)).containsExactly(974803L);
    }

    private static String query(String name, Class<?>... arguments) throws Exception {
        return Objects.requireNonNull(
                        ProviderEventRepository.class.getMethod(name, arguments).getAnnotation(Query.class))
                .value();
    }

    private static TestDatabase database() {
        String name = "event_sender_" + UUID.randomUUID().toString().replace("-", "");
        var database = PostgreSQLTestContainer.createDatabase(name);
        PostgreSQLTestContainer.applyDatabaseRoles(name);
        return PostgreSQLTestContainer.asOwner(database);
    }

    private static JdbcTemplate jdbc(TestDatabase owner) {
        return new JdbcTemplate(new DriverManagerDataSource(owner.jdbcUrl(), owner.username(), owner.password()));
    }

    private static String file(String part) throws Exception {
        return new ClassPathResource(SEED + part + ".sql").getContentAsString(StandardCharsets.UTF_8);
    }
}
