package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubEventHeaders;
import de.tum.cit.aet.hephaestus.connections.provider.github.webhook.GitHubSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;

/** The upgrade gives each waiting event the items that the server writes when it receives the same payload. */
@Tag("database")
class GitHubEventItemsMigrationTest {
    private static final String CHANGELOG = "-feat-items-of-stored-github-events.xml";
    private static final String INSERT = """
            INSERT INTO provider_event (workspace_id, provider, subject, scope_key, delivery_key, headers, payload,
                state, ended_at, attempt, failures, lease_epoch)
            SELECT 1, provider, subject, 'scope', name, '{"Kept":"value"}'::jsonb, payload, state,
                CASE state WHEN 'DONE' THEN now() END, 0, 0, 0
            FROM (VALUES (?, ?, ?, ?, ?)) event (provider, subject, name, payload, state)
            """;

    @Test
    void shouldNameTheItemsOfEveryPayloadAsTheReceiverDoes() throws Exception {
        var database = PostgreSQLTestContainer.createDatabase("github_event_items");
        PracticeMigrationFixture.upgradeBefore(database, "prod", CHANGELOG);
        var received = new TreeMap<String, Set<String>>();
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            // No workspace row: the upgrade reads only the events.
            jdbc.execute("ALTER TABLE provider_event DISABLE TRIGGER ALL");
            var mapper = new JsonMapper();
            var deriver = new GitHubSubjectKeyDeriver();
            for (var file : new PathMatchingResourcePatternResolver().getResources("classpath:github/*.json")) {
                String name = Objects.requireNonNull(file.getFilename());
                byte[] payload = file.getContentAsByteArray();
                var event = deriver.read(
                        mapper.readTree(payload), Map.of("X-GitHub-Event", name.substring(0, name.indexOf('.'))));
                received.put(name, items(event.headers().get(GitHubEventHeaders.ITEMS)));
                jdbc.update(INSERT, "github", event.subject(), name, payload, "QUEUED");
            }
            // Each place of an issue, with a pinned comment in it.
            for (String action : List.of("labeled", "deleted")) {
                byte[] pinned = """
                        {"action":"%s","repository":{"id":1},"issue":{"id":2,"pinned_comment":{"id":3}},
                         "changes":{"new_issue":{"id":4,"pinned_comment":{"id":5}}},
                         "sub_issue":{"id":6,"pinned_comment":{"id":7}},
                         "parent_issue":{"id":8,"pinned_comment":{"id":9}},
                         "blocked_issue":{"id":10,"pinned_comment":{"id":11}},
                         "blocking_issue":{"id":12,"pinned_comment":{"id":13}}}
                        """.formatted(action).getBytes(StandardCharsets.UTF_8);
                var event = deriver.read(mapper.readTree(pinned), Map.of("X-GitHub-Event", "issues"));
                received.put(action, items(event.headers().get(GitHubEventHeaders.ITEMS)));
                jdbc.update(INSERT, "github", event.subject(), action, pinned, "QUEUED");
            }
            byte[] issue = "{\"issue\":{\"id\":1}}".getBytes(StandardCharsets.UTF_8);
            jdbc.update(INSERT, "github", "github.a.b.issues", "handled", issue, "DONE");
            jdbc.update(INSERT, "gitlab", "gitlab.a.b.issue", "gitlab", issue, "QUEUED");
            jdbc.update(INSERT, "github", "github.a.b.issues", "no-json", new byte[] {'{'}, "QUEUED");
            for (String without : Set.of("handled", "gitlab", "no-json")) received.put(without, Set.of());
            connection.commit();

            PracticeMigrationFixture.upgradeOnly(liquibase, "prod", CHANGELOG);

            var upgraded = new TreeMap<String, Set<String>>();
            jdbc.query(
                    "SELECT delivery_key, headers ->> ? AS items FROM provider_event WHERE headers ->> 'Kept' = 'value'",
                    row -> {
                        upgraded.put(row.getString("delivery_key"), items(row.getString("items")));
                    },
                    GitHubEventHeaders.ITEMS);
            assertThat(upgraded).isEqualTo(received);
            assertThat(upgraded.get("issue_comment.deleted.json")).hasSize(2);
            assertThat(upgraded.get("labeled")).hasSize(13);
            assertThat(upgraded.get("deleted")).hasSize(6);

            PracticeMigrationFixture.rollbackOnly(liquibase, "prod", CHANGELOG);
            assertThat(jdbc.queryForList("SELECT DISTINCT headers::text FROM provider_event", String.class))
                    .containsExactly("{\"Kept\": \"value\"}");
        }
    }

    private static Set<String> items(@Nullable String header) {
        return header == null ? Set.of() : new TreeSet<>(Set.of(header.split(",")));
    }
}
