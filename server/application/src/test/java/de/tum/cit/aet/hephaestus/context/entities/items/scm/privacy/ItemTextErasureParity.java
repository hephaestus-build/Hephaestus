package de.tum.cit.aet.hephaestus.context.entities.items.scm.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.persistence.PracticeDatabase;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Each text store of a tool and its author trigger leave the same row (#6208). The store runs with the author triggers
 * disabled. The triggers run on a marked row. Both run in owner transactions that roll back, so each starts from the
 * same stored row. Every column is compared.
 */
public abstract class ItemTextErasureParity {
    protected static final long PROVIDER = 997_601;
    protected static final long AUTHOR = 997_611;
    protected static final long REPOSITORY = 997_621;
    private static final long WORKSPACE = 997_631;
    private static final long CONNECTION = 997_641;
    private static final long ITEM = 997_651;

    private final String tool;
    private @Nullable TestDatabase database;

    protected ItemTextErasureParity(String tool) {
        this.tool = tool;
    }

    protected abstract PersonDataCatalog.WorkStores stores(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper);

    protected abstract void seed(SchemaRowSeeder rows);

    @BeforeEach
    void seedTheWorkOfOnePerson() throws Exception {
        database = PracticeDatabase.withHistory("prod");
        try (var connection = connect()) {
            var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
            jdbc.execute("SET session_replication_role = 'replica'");
            var rows = new SchemaRowSeeder(jdbc);
            rows.insert("integration_server", Map.of("id", PROVIDER, "type", tool, "server_url", "https://tool.p6208"));
            rows.insert(
                    "provider_user",
                    Map.of(
                            "id",
                            AUTHOR,
                            "provider_user_key",
                            "97001",
                            "server_id",
                            PROVIDER,
                            "login",
                            "p6208",
                            "type",
                            "USER"));
            seed(rows);
        }
    }

    protected void assertTheTriggerLeavesTheRowOfTheStore(String table, long id) throws Exception {
        String byStore = rolledBack(jdbc -> {
            var triggers = jdbc.queryForList("""
                    SELECT tgname FROM pg_trigger WHERE tgrelid = CAST(? AS regclass) AND NOT tgisinternal
                        AND tgname ~ '^trg_.*_keeps_.*_erased$'
                    """, String.class, table);
            assertThat(triggers).isNotEmpty();
            for (String trigger : triggers) jdbc.execute("ALTER TABLE " + table + " DISABLE TRIGGER " + trigger);
            var store = store(jdbc, table);
            var selection = store.select(scope());
            assertThat(store.erase(selection, scope())).isPositive();
            return row(jdbc, table, id);
        });
        String byTrigger = rolledBack(jdbc -> {
            mark(jdbc, table, id);
            return row(jdbc, table, id);
        });

        assertThat(byTrigger).as("every column").isEqualTo(byStore);
        assertThat(rolledBack(jdbc -> row(jdbc, table, id)))
                .as("both ran on the stored row and rolled back")
                .isNotEqualTo(byStore);
    }

    /** The author trigger leaves the person who merged the work alone: another store and trigger own that name. */
    protected void assertAMarkKeepsTheMerger(String table, String merger, long id) throws Exception {
        assertThat(rolledBack(jdbc -> {
                    mark(jdbc, table, id);
                    return String.valueOf(jdbc.queryForObject(
                            "SELECT " + merger + " FROM " + table + " WHERE id = ?", Long.class, id));
                }))
                .isEqualTo(Long.toString(AUTHOR));
    }

    /**
     * A mark also clears what the index took from the text of the work: the words, the link keys and each mention,
     * whatever part of the item states it.
     */
    protected void assertAMarkClearsTheIndexOfTheText(String table, String kind, long id) throws Exception {
        assertThat(rolledBack(jdbc -> {
                    jdbc.execute("SET LOCAL session_replication_role = 'replica'");
                    var rows = new SchemaRowSeeder(jdbc);
                    rows.insert(
                            "item",
                            Map.of(
                                    "id",
                                    ITEM,
                                    "workspace_id",
                                    WORKSPACE,
                                    "kind",
                                    kind,
                                    "server_id",
                                    PROVIDER,
                                    "source_tool",
                                    tool,
                                    "native_id",
                                    Long.toString(id)));
                    // The trigger updates a row of this transaction, so PostgreSQL checks its keys again.
                    rows.insert("connection", connection());
                    rows.insert(
                            "item_connection",
                            Map.of(
                                    "workspace_id",
                                    WORKSPACE,
                                    "connection_id",
                                    CONNECTION,
                                    "item_id",
                                    ITEM,
                                    "source_tool",
                                    tool,
                                    "server_id",
                                    PROVIDER));
                    jdbc.update("""
                            UPDATE item_connection SET words = to_tsvector('simple', 'plan'), link_keys = ARRAY['key']
                            WHERE workspace_id = ? AND item_id = ?
                            """, WORKSPACE, ITEM);
                    for (String part : List.of("text", "comment"))
                        rows.insert(
                                "item_relation",
                                Map.of(
                                        "workspace_id",
                                        WORKSPACE,
                                        "connection_id",
                                        CONNECTION,
                                        "from_item_id",
                                        ITEM,
                                        "kind",
                                        "mentions",
                                        "to_link",
                                        "a".repeat(64),
                                        "from_part",
                                        part,
                                        "to_part",
                                        ""));
                    jdbc.execute("SET LOCAL session_replication_role = 'origin'");
                    mark(jdbc, table, id);
                    return Objects.requireNonNull(jdbc.queryForObject("""
                            SELECT (SELECT count(*) FROM item_relation r
                                    WHERE r.workspace_id = c.workspace_id AND r.from_item_id = c.item_id)
                                || ' mentions, index cleared: ' || (c.words IS NULL AND c.link_keys IS NULL)::text
                            FROM item_connection c WHERE c.workspace_id = ? AND c.item_id = ?
                            """, String.class, WORKSPACE, ITEM));
                }))
                .isEqualTo("0 mentions, index cleared: true");
    }

    private Map<String, Object> connection() {
        boolean gitLab = tool.equals("GITLAB");
        var row = new HashMap<String, Object>(Map.of(
                "id",
                CONNECTION,
                "workspace_id",
                WORKSPACE,
                "kind",
                tool,
                "server_id",
                PROVIDER,
                "state",
                "ACTIVE",
                "config",
                gitLab ? "{\"mode\":\"GITLAB\"}" : "{\"mode\":\"GITHUB_PAT\"}",
                "origin",
                "https://tool.p6208",
                "server_url",
                "https://tool.p6208"));
        if (gitLab) row.put("gitlab_group_id", 1L);
        return row;
    }

    protected PersonDataCatalog.Store store(JdbcTemplate jdbc, String table) {
        PersonDataContributor found =
                stores(
                                new NamedParameterJdbcTemplate(jdbc),
                                JsonMapper.builder().build())
                        .contributors()
                        .stream()
                        .filter(contributor -> contributor.store().equals(table))
                        .findFirst()
                        .orElseThrow();
        return (PersonDataCatalog.Store) found;
    }

    protected static PersonScope scope() {
        return new PersonScope(null, List.of(), List.of(AUTHOR));
    }

    private static void mark(JdbcTemplate jdbc, String table, long id) {
        jdbc.update("UPDATE " + table + " SET authored_text_erased = true WHERE id = ?", id);
    }

    protected interface Step {
        String on(JdbcTemplate jdbc) throws Exception;
    }

    /** Runs one step in an owner transaction that rolls back, so each step starts from the stored rows. */
    protected String rolledBack(Step step) throws Exception {
        try (var connection = connect()) {
            connection.setAutoCommit(false);
            try {
                return step.on(new JdbcTemplate(new SingleConnectionDataSource(connection, true)));
            } finally {
                connection.rollback();
            }
        }
    }

    protected static String row(JdbcTemplate jdbc, String table, long id) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT to_jsonb(t)::text FROM " + table + " t WHERE t.id = ?", String.class, id));
    }

    private Connection connect() throws SQLException {
        var migrated = Objects.requireNonNull(database);
        return DriverManager.getConnection(migrated.jdbcUrl(), migrated.username(), migrated.password());
    }
}
