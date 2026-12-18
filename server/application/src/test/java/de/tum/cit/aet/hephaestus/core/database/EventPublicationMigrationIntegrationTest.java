package de.tum.cit.aet.hephaestus.core.database;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import liquibase.Liquibase;
import liquibase.changelog.ChangeSet;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.support.AbstractApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.modulith.events.core.EventListenerMethodMetadata;
import org.springframework.transaction.event.TransactionalApplicationListenerMethodAdapter;
import org.springframework.util.ClassUtils;

class EventPublicationMigrationIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private AbstractApplicationContext context;

    @Test
    void shouldResolveAccountPublicationsWhenThePilotMoves() throws Exception {
        verifyMove("pilot", "1797584400000-1", 3, 1);
    }

    private void verifyMove(String move, String id, int listeners, int events) throws Exception {
        var changes = fixtures(move);
        assertThat(changes).hasSize(listeners);
        assertThat(changes).extracting(change -> change.before().listener()).doesNotHaveDuplicates();
        assertThat(changes).extracting(change -> change.after().listener()).doesNotHaveDuplicates();
        var movedEvents = changes.stream()
                .filter(change -> !change.before().event().equals(change.after().event()))
                .toList();
        assertThat(movedEvents).hasSize(events);
        assertThat(movedEvents).extracting(change -> change.before().event()).doesNotHaveDuplicates();

        var handlers = registeredHandlers();
        String path = changelog(move);
        var database = TestDatabaseCleanup.createMigratedDatabase("publication_" + move);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        path,
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            var log = liquibase.getDatabaseChangeLog();
            assertThat(log.getChangeSets()).hasSize(1);
            var migration = log.getChangeSets().getFirst();
            assertThat(migration.getId()).isEqualTo(id);
            assertThat(migration.getAuthor()).isEqualTo("hephaestus");
            assertThat(jdbc.queryForList(
                            "SELECT filename FROM databasechangelog WHERE id = ? AND author = 'hephaestus'",
                            String.class,
                            id))
                    .containsExactly(path);

            var rows = new ArrayList<Row>();
            for (var change : changes) {
                rows.add(insert(jdbc, change, false));
                rows.add(insert(jdbc, change, true));
            }
            var controls = boundaryCases(movedEvents.getFirst()).stream()
                    .map(change -> insert(jdbc, change, false))
                    .toList();
            // Liquibase already recorded the migration. Direct execution replays just this change set.
            for (int pass = 0; pass < 2; pass++) {
                assertThat(migration.execute(log, liquibase.getDatabase())).isEqualTo(ChangeSet.ExecType.EXECUTED);
                for (var row : rows) {
                    var stored = row.read(jdbc);
                    assertThat(stored).isEqualTo(row.change().after());
                    assertRegistered(stored, handlers);
                }
                for (var row : controls) {
                    assertThat(row.read(jdbc)).isEqualTo(row.change().after());
                }
            }
            migration.rollback(liquibase.getDatabase());
            rows.addAll(controls);
            for (var row : rows) {
                assertThat(row.read(jdbc)).isEqualTo(row.change().before());
            }
        }
    }

    private static String changelog(String move) throws IOException {
        String slug = "move-" + move;
        var files = new PathMatchingResourcePatternResolver()
                .getResources("classpath*:db/changelog/next/*-" + slug + ".xml");
        assertThat(files).hasSize(1);
        String filename = requireNonNull(files[0].getFilename());
        assertThat(filename).matches("[0-9]{14}-" + slug + "\\.xml");
        return "db/changelog/next/" + filename;
    }

    private Map<String, Method> registeredHandlers() {
        var environment = context.getEnvironment();
        assertThat(environment.getRequiredProperty("spring.modulith.events.registry-trigger-annotation"))
                .isEqualTo(ApplicationModuleListener.class.getName());
        var registry = EventListenerMethodMetadata.of(() -> environment);
        return context.getApplicationListeners().stream()
                .filter(TransactionalApplicationListenerMethodAdapter.class::isInstance)
                .map(TransactionalApplicationListenerMethodAdapter.class::cast)
                .filter(registry::triggersRegistry)
                .collect(Collectors.toMap(
                        TransactionalApplicationListenerMethodAdapter::getListenerId,
                        TransactionalApplicationListenerMethodAdapter::getTargetMethod));
    }

    private void assertRegistered(Identity stored, Map<String, Method> handlers) {
        var event = ClassUtils.resolveClassName(stored.event(), context.getClassLoader());
        assertThat(event.getName()).isEqualTo(stored.event());
        var method = requireNonNull(handlers.get(stored.listener()), stored.listener());
        assertThat(method.getParameterTypes()).containsExactly(event);
        assertThat(stored.listener()).isEqualTo(ClassUtils.getQualifiedMethodName(method) + "(" + stored.event() + ")");
    }

    private record Identity(String event, String listener) {
        static Identity of(String method, String type) {
            String root = "de.tum.cit.aet.hephaestus.";
            String event = root + type;
            return new Identity(event, root + method + "(" + event + ")");
        }
    }

    private record Change(Identity before, Identity after) {}

    // Relative binary names keep historical signatures outside the package rewrite.
    // Each line gives the method and event before the move, then the method and event after it.
    private static List<Change> fixtures(String move) throws IOException {
        return new ClassPathResource("db/publication-moves/" + move + ".txt")
                .getContentAsString(StandardCharsets.UTF_8)
                .lines()
                .map(line -> {
                    var names = line.split(" ");
                    assertThat(names).as(line).hasSize(4);
                    return new Change(Identity.of(names[0], names[1]), Identity.of(names[2], names[3]));
                })
                .toList();
    }

    private static List<Change> boundaryCases(Change change) {
        String old = change.before().event();
        String moved = change.after().event();
        var untouched = new Identity(
                old + "$Other", "x" + old + ".on(" + old + "Extra," + old + "$Other," + old + "-tag,:" + old + ")");
        return List.of(
                new Change(untouched, untouched),
                new Change(
                        new Identity("prefix." + old, old + ".on(" + old + "," + old + ")"),
                        new Identity("prefix." + old, moved + ".on(" + moved + "," + moved + ")")),
                new Change(new Identity(old, "stable"), new Identity(moved, "stable")),
                new Change(new Identity(old + "Extra", old), new Identity(old + "Extra", moved)));
    }

    private record Row(UUID id, Change change, boolean completed) {
        Identity read(JdbcTemplate jdbc) {
            return requireNonNull(jdbc.queryForObject(
                    """
                    SELECT event_type, listener_id FROM event_publication
                    WHERE id = ? AND (completion_date IS NOT NULL) = ? AND status = ?
                      AND serialized_event = ? AND completion_attempts = 2
                    """,
                    (rs, index) -> new Identity(requireNonNull(rs.getString(1)), requireNonNull(rs.getString(2))),
                    id,
                    completed,
                    completed ? "COMPLETED" : "FAILED",
                    payload(change)));
        }
    }

    private static String payload(Change change) {
        return "{\"type\":\"" + change.before().event() + "\"}";
    }

    private static Row insert(JdbcTemplate jdbc, Change change, boolean completed) {
        var row = new Row(UUID.randomUUID(), change, completed);
        jdbc.update(
                """
                INSERT INTO event_publication
                    (id, event_type, listener_id, serialized_event, publication_date, completion_date, status, completion_attempts)
                VALUES (?, ?, ?, ?, now(), CASE WHEN ? THEN now() END, ?, 2)
                """,
                row.id(),
                change.before().event(),
                change.before().listener(),
                payload(change),
                completed,
                completed ? "COMPLETED" : "FAILED");
        return row;
    }
}
