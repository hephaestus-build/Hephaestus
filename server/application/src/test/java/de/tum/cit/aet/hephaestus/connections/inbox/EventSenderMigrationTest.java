package de.tum.cit.aet.hephaestus.connections.inbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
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
        jdbc.update("""
                UPDATE provider_event SET state = 'LEASED', leased_until = available_at, lease_epoch = 9
                WHERE id = 974802
                """);
        jdbc.update("""
                UPDATE provider_event SET state = 'DONE', ended_at = received_at, payload = ''::bytea,
                    headers = '{"traceparent":"parent","tracestate":"state","baggage":"bag"}'
                WHERE id = 974805
                """);
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        jdbc.execute(file("expect"));
        assertThat(jdbc.queryForList("""
                SELECT id FROM provider_event WHERE workspace_id = 974801 AND (
                    (id = 974802 AND state = 'LEASED' AND leased_until = available_at AND lease_epoch = 9)
                    OR (id = 974805 AND state = 'DONE' AND ended_at = received_at AND octet_length(payload) = 0
                        AND trace_context = '{"traceparent":"parent","tracestate":"state","baggage":"bag"}'))
                ORDER BY id
                """, Long.class)).containsExactly(974802L, 974805L);

        // Exercise the server's own statements on the upgraded rows. The migration database has no application context.
        var events = new NamedParameterJdbcTemplate(jdbc);
        var replay = query("replay", Long.class, long.class, long.class);
        assertThat(events.queryForList(replay, Map.of("workspaceId", 974801L, "id", 974801L, "actor", 1L)))
                .hasSize(1);
        assertThat(jdbc.queryForObject("""
                SELECT convert_from(payload, 'UTF8') FROM provider_event
                WHERE id = 974801 AND state = 'QUEUED' AND replayed_by = 1 AND error_class IS NULL
                """, String.class)).isEqualTo("{\"event\":{\"ts\":\"100.1\"}}");

        var end = query("endAbout", long.class, String.class, Long.class, String.class, long.class);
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
            var parameters = new MapSqlParameterSource("workspaceId", 974801L)
                    .addValue("provider", entry.getValue())
                    .addValue("connectionId", null)
                    .addValue("resource", entry.getKey())
                    .addValue("handledEvent", 0L);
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
        int inserted = jdbc.update("""
                INSERT INTO provider_event (workspace_id, provider, subject, scope_key, delivery_key, headers,
                                            payload, state, attempt, failures, lease_epoch)
                SELECT 974801, 'gitlab', 'gitlab.?connection.' || cid || '.issue', '974801:gitlab.?connection.' || cid, name,
                       (CAST(? AS jsonb) - missing) || extra::jsonb, convert_to(name, 'UTF8'), 'QUEUED', 0, 0, 0
                FROM (VALUES ('group', '7', '', '{}'), ('project', '7', '', '{"Hephaestus-Route-Project-Id":"99"}'),
                     ('empty', '7', '', '{"Hephaestus-Route-Project-Id":""}'),
                     ('null', '7', '', '{"Hephaestus-Route-Project-Id":null}'),
                     ('text', '7', '', '{"Hephaestus-Route-Project-Id":"abc"}'),
                     ('overflow', '7', '', '{"Hephaestus-Route-Project-Id":"9223372036854775808"}'),
                     ('short', '7', '', '{"Hephaestus-Route-Hook":"1-1-1-1-1"}'),
                     ('partial', '7', 'Hephaestus-Route-Lifecycle', '{}'),
                     ('connection-zero', '0', '', '{}'), ('connection-padded', '07', '', '{}'),
                     ('workspace-zero', '7', '', '{"Hephaestus-Route-Workspace":"0"}'),
                     ('workspace-padded', '7', '', '{"Hephaestus-Route-Workspace":"0974801"}'),
                     ('group-zero', '7', '', '{"Hephaestus-Route-Group-Id":"0"}'),
                     ('group-padded', '7', '', '{"Hephaestus-Route-Group-Id":"042"}'),
                     ('project-zero', '7', '', '{"Hephaestus-Route-Project-Id":"0"}'),
                     ('project-padded', '7', '', '{"Hephaestus-Route-Project-Id":"099"}'),
                     ('other-subject', '7', '', '{}'),
                     ('lifecycle-zero', '7', '', '{"Hephaestus-Route-Lifecycle":"0"}'),
                     ('lifecycle-padded', '7', '', '{"Hephaestus-Route-Lifecycle":"03"}')
                ) route(name, cid, missing, extra)
                """, PROOF);
        jdbc.update("""
                UPDATE provider_event SET subject = 'gitlab.group.7.issue', scope_key = '974801:gitlab.group.7'
                WHERE workspace_id = 974801 AND provider = 'gitlab' AND delivery_key = 'other-subject'
                """);
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        var mapper = new JsonMapper();
        var rows = jdbc.query("""
                SELECT sender::text FROM provider_event WHERE workspace_id = 974801 AND provider = 'gitlab'
                  AND sender IS NOT NULL ORDER BY delivery_key
                """, (row, index) -> mapper.readValue(row.getString(1), ProviderEvent.Sender.class));
        assertThat(rows).containsExactly(webhook(null, 3), webhook(null, 0), webhook(99L, 3));
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM provider_event WHERE workspace_id = 974801 AND provider = 'gitlab'
                  AND state = 'QUEUED' AND payload = convert_to(delivery_key, 'UTF8')
                """, Integer.class)).isEqualTo(inserted);
    }

    @Test
    void shouldKeepThePayloadButHoldAnEventFromAnOriginThatIsNotCanonical() throws Exception {
        var owner = database();
        PracticeMigrationFixture.upgradeBefore(owner, "prod", CHANGELOG);
        var jdbc = jdbc(owner);
        jdbc.execute(file("seed"));
        // ScmOrigin accepts this port, but the migration requires a port in the TCP range.
        String outOfRange = "https://gitlab.com:65536";
        var origins = List.of(
                outOfRange,
                "https://gitlab.fixture.invalid",
                "https://gitlab.example.test",
                "https://gitlab.lrz.de",
                "https://gitlab.example.com:8443",
                "http://127.0.0.1:8929",
                "https://[2606:4700:4700:0:0:0:0:1111]",
                "not-an-origin",
                "https://GitLab.com",
                "https://gitlab.com/",
                "https://gitlab.com/path",
                "https://user@gitlab.com",
                "https://gitlab.com:443",
                "http://gitlab.com:80",
                "https://gitlab.com:08443",
                "https://gitlab.com?query",
                "https://gitlab.com#fragment",
                "https://[2606:4700:4700::1111]",
                "https://[0:0:0:0:0:ffff:7f00:1]",
                "http://256.1.1.1");
        for (String origin : origins) {
            jdbc.update("""
                    INSERT INTO provider_event (workspace_id, provider, subject, scope_key, delivery_key, headers,
                                                payload, state, attempt, failures, lease_epoch)
                    VALUES (974801, 'gitlab', 'gitlab.?connection.7.issue', '974801:gitlab.?connection.7', ?,
                            CAST(? AS jsonb) || jsonb_build_object('Hephaestus-Route-Origin', CAST(? AS text)),
                            convert_to(?, 'UTF8'), 'QUEUED', 0, 0, 0)
                    """, origin, PROOF, origin, origin);
        }
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
        for (String origin : origins) {
            var stored = jdbc.queryForObject("""
                    SELECT CASE WHEN sender IS NULL THEN '' ELSE sender ->> 'serverUrl' END FROM provider_event
                    WHERE workspace_id = 974801 AND provider = 'gitlab' AND delivery_key = ?
                      AND payload = convert_to(delivery_key, 'UTF8')
                    """, String.class, origin);
            String expected = origin.equals(outOfRange)
                    ? ""
                    : ScmOrigin.of(origin).filter(origin::equals).orElse("");
            assertThat(stored).as(origin).isEqualTo(expected);
        }
    }

    private static ProviderEvent.Webhook webhook(@Nullable Long project, long lifecycle) {
        return new ProviderEvent.Webhook(
                "https://gitlab.com", 974801, 7, 42, new UUID(0, 1), new UUID(0, 2), project, lifecycle);
    }

    @Test
    void shouldKeepTheOriginalRowsWhenTheUpgradeRefusesAField() throws Exception {
        var owner = database();
        // Leave an earlier change set pending. A refusal must stop that change set too.
        PracticeMigrationFixture.upgradeBefore(owner, "prod", "-fix-end-open-reviews-without-a-job.xml");
        var jdbc = jdbc(owner);
        jdbc.execute(file("seed"));
        String history = "SELECT count(*) FROM databasechangelog";
        var before = jdbc.queryForObject(history, Long.class);
        var mapper = new JsonMapper();
        for (var field : List.of(
                Map.of("Hephaestus-Unknown", "x"),
                Map.of("hephaestus-producer", "MENTOR"),
                Map.of("Hephaestus-Source-Server-Url", "x".repeat(2049)),
                Map.of("Hephaestus-Slack-Source-Author", "x".repeat(256)),
                Map.of("Hephaestus-Producer", "x".repeat(17)),
                Map.of("Hephaestus-GitHub-Items", "issue:1,,repository:2"),
                Map.of("Hephaestus-Outline-Document", ""),
                Map.of("Hephaestus-Outline-Collection", ""),
                Map.of("Hephaestus-Slack-Source", ""),
                Map.of("traceparent", Map.of("bad", "value")),
                Map.of("tracestate", List.of("bad")),
                Map.of("baggage", 1))) {
            var json = mapper.writeValueAsString(field);
            jdbc.update("UPDATE provider_event SET headers = CAST(? AS jsonb) WHERE id = 974805", json);
            assertThatThrownBy(() -> PostgreSQLTestContainer.migrateDatabase(owner, "prod"))
                    .as(field.keySet().toString())
                    .isInstanceOf(IllegalStateException.class)
                    .hasStackTraceContaining("A stored webhook event has an unknown field")
                    .hasStackTraceContaining("Stop every role before the upgrade converts stored webhook events")
                    .hasStackTraceContaining("admin/upgrade#if-migration-fails");
            assertThat(jdbc.queryForObject(history, Long.class)).isEqualTo(before);
            assertThat(jdbc.queryForObject(
                            "SELECT headers = CAST(? AS jsonb) FROM provider_event WHERE id = 974805",
                            Boolean.class,
                            json))
                    .isTrue();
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
        PostgreSQLTestContainer.migrateDatabase(owner, "prod");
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
