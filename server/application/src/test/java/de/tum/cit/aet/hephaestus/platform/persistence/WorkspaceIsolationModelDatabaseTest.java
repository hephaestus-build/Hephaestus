package de.tum.cit.aet.hephaestus.platform.persistence;

import static java.util.stream.Collectors.joining;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.ModelSeeds;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * Compares what the application role reads and writes with a small model, after each step of a random sequence.
 *
 * <p>A copy of the schema keeps only the policies and the grants. Then one minimal row fits every table, and no key,
 * check or trigger can refuse a step before a policy does. No statement names the bound workspace, so only the policies
 * keep the workspaces apart. {@link ModelSeeds} says how to replay a failure.
 */
@Tag("database")
@ExtendWith(TestDatabaseCleanup.class)
class WorkspaceIsolationModelDatabaseTest {
    private static final int REFUSED = -1;
    /** Each kind of step once, in a random order, and then any. */
    private static final int STEPS = 12;

    /** Two workspaces of one organization and one of another. The value is the organization. */
    private static final Map<Long, Long> WORKSPACES = Map.of(11L, 1L, 12L, 1L, 21L, 2L);

    private enum Step {
        CREATE,
        CHANGE,
        DELETE,
        MOVE,
        PLANT,
        SWITCH,
        RETRY,
        ROLL_BACK,
        DISCONNECT
    }

    @Test
    void everyWorkspaceReadsAndWritesOnlyItsOwnRows() throws IOException {
        var database = policiesOnly("isolation_model");
        for (long seed : ModelSeeds.atLeast(4)) run(database, tables(), seed);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "CREATE POLICY loose ON board_feedback FOR SELECT TO hephaestus_app USING (true)",
                "CREATE POLICY loose ON board_feedback FOR UPDATE TO hephaestus_app USING (true) WITH CHECK (true)",
                "CREATE POLICY loose ON board_feedback FOR INSERT TO hephaestus_app WITH CHECK (true)",
                "CREATE POLICY loose ON board_feedback FOR DELETE TO hephaestus_app USING (true)",
                "ALTER POLICY board_feedback_owner ON board_feedback"
                        + " USING (workspace_id = COALESCE(current_owner_workspace(), workspace_id))"
            })
    void oneLooserPolicyFails(String change) {
        var database = policiesOnly("isolation_model_" + Math.floorMod(change.hashCode(), 100_000));
        PostgreSQLTestContainer.ownerJdbc(database).execute(change);
        assertThatThrownBy(() -> {
                    for (long seed = 1; seed <= 8; seed++) run(database, List.of("board_feedback"), seed);
                })
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("board_feedback");
    }

    private static void run(TestDatabase database, List<String> tables, long seed) {
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        var random = new Random(seed);
        var done = new ArrayList<String>();
        // Table, then workspace, then the rows as "key marker".
        var model = new TreeMap<String, Map<Long, List<String>>>();
        var first = new StringBuilder();
        for (String table : tables) {
            first.append("DELETE FROM ").append(table).append(';');
            model.put(table, new TreeMap<>());
        }
        WORKSPACES.forEach((workspace, organization) -> {
            first.append("SET hephaestus.organization_id = ")
                    .append(organization)
                    .append(';');
            for (String table : tables) {
                first.append(insert(table, workspace, workspace)).append(';');
                model.get(table).put(workspace, new ArrayList<>(List.of(workspace + " new")));
            }
        });
        owner.execute(first.toString());
        var app = PostgreSQLTestContainer.asApplication(database);
        try (var connection = new SingleConnectionDataSource(app.jdbcUrl(), app.username(), app.password(), true)) {
            var jdbc = new JdbcTemplate(connection);
            long bound = bind(jdbc, random, done);
            Step last = Step.CREATE;
            var steps = new ArrayList<>(List.of(Step.values()));
            Collections.shuffle(steps, random);
            while (steps.size() < STEPS) steps.add(Step.values()[random.nextInt(Step.values().length)]);
            for (int step = 1; step <= STEPS; step++) {
                Step next = steps.get(step - 1);
                if (next == Step.RETRY) next = last;
                done.add(next + " in " + bound);
                String history = "seed " + seed + ": " + done;
                switch (next) {
                    case SWITCH -> bound = bind(jdbc, random, done);
                    case DISCONNECT -> {
                        jdbc.execute("RESET hephaestus.owner_workspace");
                        var silent = new ArrayList<String>();
                        for (String table : tables)
                            for (String statement : List.of(
                                    "SELECT 1 FROM " + table,
                                    "UPDATE " + table + " SET model_marker = 'nobody'",
                                    "DELETE FROM " + table)) {
                                int rows = changed(jdbc, statement);
                                // PostgreSQL asks for the workspace only when it finds a row of the organization.
                                if (rows != REFUSED && (rows > 0 || held(model, table, WORKSPACES.get(bound))))
                                    silent.add(statement + ": " + rows);
                            }
                        assertThat(silent)
                                .as("%s: no refusal, with no workspace", history)
                                .isEmpty();
                        bound = bind(jdbc, random, done);
                    }
                    case ROLL_BACK -> {
                        for (String table : tables)
                            for (String statement : List.of(insert(table, bound, step), "DELETE FROM " + table)) {
                                jdbc.execute("BEGIN");
                                changed(jdbc, statement);
                                jdbc.execute("ROLLBACK");
                            }
                    }
                    default -> {
                        long target = other(bound, random);
                        for (String table : tables) apply(next, table, jdbc, bound, target, step, model, history);
                    }
                }
                last = next;
                assertSame(history + ", stored", flat(model, null), rows(owner, tables));
                assertSame(history + ", read in " + bound, flat(model, bound), rows(jdbc, tables));
            }
        }
    }

    /** Names only the rows that differ: the whole database does not fit a message. */
    private static void assertSame(String when, List<String> model, List<String> database) {
        var missing = new ArrayList<>(model);
        database.forEach(missing::remove);
        var foreign = new ArrayList<>(database);
        model.forEach(foreign::remove);
        assertThat(missing).as("%s: rows that the database lacks", when).isEmpty();
        assertThat(foreign).as("%s: rows that the model does not have", when).isEmpty();
    }

    /** Runs the step on one table, and on the model if the policies let the workspace do it. */
    private static void apply(
            Step step,
            String table,
            JdbcTemplate jdbc,
            long bound,
            long target,
            int number,
            Map<String, Map<Long, List<String>>> model,
            String history) {
        List<String> own = model.get(table).get(bound);
        switch (step) {
            case CREATE -> {
                if (changed(jdbc, insert(table, bound, number)) > 0) own.add(number + " new");
            }
            case CHANGE -> {
                if (changed(jdbc, "UPDATE " + table + " SET model_marker = 'changed " + number + "'") > 0)
                    own.replaceAll(row -> row.substring(0, row.indexOf(' ')) + " changed " + number);
            }
            case DELETE -> {
                if (changed(jdbc, "DELETE FROM " + table) > 0) own.clear();
            }
            // The row stays where it is: the comparison after the step proves it, also if nothing was refused.
            case MOVE -> changed(jdbc, "UPDATE " + table + " SET workspace_id = " + target);
            case PLANT ->
                assertThat(changed(jdbc, insert(table, target, number)))
                        .as("%s, a row for %s in %s", history, target, table)
                        .isEqualTo(REFUSED);
            default -> throw new AssertionError(step);
        }
    }

    private static String insert(String table, long workspace, long key) {
        return "INSERT INTO " + table + " (workspace_id, model_key, model_marker) VALUES (" + workspace + ", " + key
                + ", 'new')";
    }

    private static long bind(JdbcTemplate jdbc, Random random, List<String> done) {
        long workspace = new TreeSet<>(WORKSPACES.keySet()).stream().toList().get(random.nextInt(WORKSPACES.size()));
        jdbc.execute("SET hephaestus.organization_id = " + WORKSPACES.get(workspace)
                + "; SET hephaestus.owner_workspace = " + workspace);
        done.add("bound to " + workspace);
        return workspace;
    }

    private static boolean held(Map<String, Map<Long, List<String>>> model, String table, Long organization) {
        return model.get(table).entrySet().stream()
                .anyMatch(rows -> organization.equals(WORKSPACES.get(rows.getKey()))
                        && !rows.getValue().isEmpty());
    }

    private static long other(long bound, Random random) {
        var others = new TreeSet<>(WORKSPACES.keySet());
        others.remove(bound);
        return List.copyOf(others).get(random.nextInt(others.size()));
    }

    /**
     * The number of rows that the statement changed or read. Only the refusal of a policy, a grant or a missing
     * workspace is {@link #REFUSED}. Each other error fails the test.
     */
    private static int changed(JdbcTemplate jdbc, String statement) {
        try {
            return statement.startsWith("SELECT") ? jdbc.queryForList(statement).size() : jdbc.update(statement);
        } catch (DataAccessException refusal) {
            if (refusal.getRootCause() instanceof SQLException cause && "42501".equals(cause.getSQLState()))
                return REFUSED;
            throw refusal;
        }
    }

    private static List<String> rows(JdbcTemplate jdbc, List<String> tables) {
        return jdbc.queryForList(
                tables.stream()
                        .map(table -> "SELECT '" + table + " in ' || workspace_id || ': ' || model_key"
                                + " || ' ' || model_marker FROM " + table)
                        .collect(joining(" UNION ALL ")),
                String.class);
    }

    private static List<String> flat(Map<String, Map<Long, List<String>>> model, Long bound) {
        var rows = new ArrayList<String>();
        model.forEach((table, workspaces) -> workspaces.forEach((workspace, held) -> {
            if (bound == null || bound.equals(workspace))
                held.forEach(row -> rows.add(table + " in " + workspace + ": " + row));
        }));
        return rows;
    }

    private static List<String> tables() throws IOException {
        var names = new TreeSet<>(TableScope.WORKSPACE.tables());
        Files.readAllLines(Path.of("src/test/resources/architecture/legacy-owner-policies.txt"))
                .forEach(names::remove);
        return List.copyOf(names);
    }

    private static TestDatabase policiesOnly(String name) {
        var database = TestDatabaseCleanup.createMigratedDatabase(name);
        var owner = PostgreSQLTestContainer.ownerJdbc(database);
        owner.execute("""
                INSERT INTO organization (id, name, host) VALUES (1, 'One', 'one.example.test'),
                    (2, 'Two', 'two.example.test') ON CONFLICT DO NOTHING;
                INSERT INTO workspace (organization_id, id, slug, display_name, status) VALUES
                    (1, 11, 'alpha', 'Alpha', 'ACTIVE'), (1, 12, 'bravo', 'Bravo', 'ACTIVE'),
                    (2, 21, 'charlie', 'Charlie', 'ACTIVE');
                INSERT INTO integration_server (organization_id, id, type, server_url) VALUES
                    (1, 1, 'GITHUB', 'https://github.com'), (2, 2, 'GITHUB', 'https://github.com');
                INSERT INTO github.organization (id, native_id, login, server_id) VALUES
                    (1, 1, 'one', 1), (2, 2, 'two', 2);
                -- This policy also asks for the organization at the tool.
                ALTER TABLE github.workspace_organization ALTER organization_id
                    SET DEFAULT current_setting('hephaestus.organization_id')::bigint;
                """);
        owner.execute(TableScope.WORKSPACE.tables().stream().map("""
                DO $$
                DECLARE
                    target regclass := '%1$s';
                    part record;
                BEGIN
                    FOR part IN SELECT conname FROM pg_constraint
                        WHERE conrelid = target AND contype NOT IN ('n', 't') ORDER BY contype IN ('p', 'u') LOOP
                        EXECUTE format('ALTER TABLE %%s DROP CONSTRAINT IF EXISTS %%I CASCADE', target, part.conname);
                    END LOOP;
                    FOR part IN SELECT indexrelid::regclass AS name FROM pg_index
                        WHERE indrelid = target AND indisunique LOOP
                        EXECUTE format('DROP INDEX %%s', part.name);
                    END LOOP;
                    FOR part IN SELECT attname FROM pg_attribute
                        WHERE attrelid = target AND attnum > 0 AND attnotnull AND attidentity = '' LOOP
                        EXECUTE format('ALTER TABLE %%s ALTER COLUMN %%I DROP NOT NULL', target, part.attname);
                    END LOOP;
                    EXECUTE format('ALTER TABLE %%s DISABLE TRIGGER USER, ADD COLUMN model_key bigint,'
                        ' ADD COLUMN model_marker text', target);
                END $$;
                """::formatted).collect(joining()));
        return database;
    }
}
