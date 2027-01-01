package de.tum.cit.aet.hephaestus.testconfig;

import static java.util.stream.Collectors.joining;

import de.tum.cit.aet.hephaestus.platform.persistence.RowSweepAdmissionKey;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/**
 * Deletes the rows of a test database, and touches only the tables that hold one.
 *
 * <p>A test writes to a few tables of several hundred. TRUNCATE would give each of them, and each of its indexes, a new
 * file, and would make every connection forget its plans and its catalog entries. An empty table needs neither, so the
 * eraser first asks which tables hold a row, and deletes from those.
 *
 * <p>It connects as the container's superuser in the replica role. Then row security hides no row from it, and neither
 * an append-only trigger nor the order of the foreign keys refuses the delete.
 */
final class TestDatabaseEraser {

    /**
     * Kept between tests. ShedLock caches known lock rows; deleting them can strand acquisition until the context
     * restarts. {@code provenance_signing_key} holds the key that the start-up bootstrap made for this context; only the
     * bootstrap makes one, so an erased table would leave every later signature without a key.
     */
    private static final Set<String> KEPT_TABLES =
            Set.of("databasechangelog", "databasechangeloglock", "shedlock", "provenance_signing_key");

    private static final String SECRETS = "system_secret";

    private static final Map<String, TestDatabaseEraser> ERASERS = new ConcurrentHashMap<>();

    private final String jdbcUrl;
    private @Nullable Connection connection;

    private TestDatabaseEraser(String jdbcUrl) {
        this.jdbcUrl = jdbcUrl;
    }

    /** The eraser of a database. The test contexts of one database share it and its connection. */
    static TestDatabaseEraser of(String jdbcUrl) {
        return ERASERS.computeIfAbsent(jdbcUrl, TestDatabaseEraser::new);
    }

    /**
     * Deletes every row outside {@link #KEPT_TABLES} in one transaction, except the first organization and sweep key. It
     * fails with {@code lock_not_available} when another transaction holds a table for a write.
     */
    synchronized void erase() throws SQLException {
        Connection connection = connection();
        try (Statement statement = connection.createStatement()) {
            List<String> tables = applicationTables(statement);
            // This mode refuses writers, not readers. No row can appear between the question and the delete.
            statement.execute("LOCK TABLE "
                    + tables.stream().map(TestDatabaseEraser::quoted).collect(joining(", "))
                    + " IN EXCLUSIVE MODE NOWAIT");
            for (String table : filled(connection, tables)) {
                String kept = switch (table) {
                    case SECRETS -> " WHERE name <> '" + RowSweepAdmissionKey.NAME + "'";
                    case "organization" -> " WHERE NOT first_organization";
                    default -> "";
                };
                statement.addBatch("DELETE FROM " + quoted(table) + kept);
            }
            statement.executeBatch();
            connection.commit();
        } catch (SQLException failure) {
            rollback(connection, failure);
            throw failure;
        }
    }

    /** A connection that cannot roll back is broken. The next cleanup opens another one. */
    private void rollback(Connection broken, SQLException failure) {
        try {
            broken.rollback();
        } catch (SQLException rollback) {
            failure.addSuppressed(rollback);
            connection = null;
            try {
                broken.close();
            } catch (SQLException close) {
                failure.addSuppressed(close);
            }
        }
    }

    private Connection connection() throws SQLException {
        Connection current = connection;
        // A test can end every other connection of the database.
        if (current == null || !current.isValid(5)) {
            var administrator = PostgreSQLTestContainer.administrator();
            var properties = new Properties();
            properties.setProperty("user", administrator.username());
            properties.setProperty("password", administrator.password());
            properties.setProperty("options", "-c session_replication_role=replica -c statement_timeout=30s");
            // A server that no longer answers ends the cleanup too, in seconds.
            properties.setProperty("socketTimeout", "60");
            // The question about every table runs before each test. The server then plans it once.
            properties.setProperty("prepareThreshold", "1");
            current = DriverManager.getConnection(jdbcUrl, properties);
            current.setAutoCommit(false);
            connection = current;
        }
        return current;
    }

    /** The tables that hold a row, from one statement with one column for each table. */
    private static List<String> filled(Connection connection, List<String> tables) throws SQLException {
        String question = tables.stream()
                .map(table -> "EXISTS (SELECT FROM " + quoted(table) + ")")
                .collect(joining(", ", "SELECT ", ""));
        List<String> filled = new ArrayList<>();
        // pgjdbc keeps the server's prepared statement of an equal text.
        try (PreparedStatement statement = connection.prepareStatement(question);
                ResultSet answer = statement.executeQuery()) {
            answer.next();
            for (int column = 1; column <= tables.size(); column++) {
                if (answer.getBoolean(column)) filled.add(tables.get(column - 1));
            }
        }
        return filled;
    }

    /** The tables, without the partitions: a statement on a partitioned table covers them. */
    private static List<String> applicationTables(Statement statement) throws SQLException {
        List<String> tables = new ArrayList<>();
        try (ResultSet names = statement.executeQuery("SELECT " + OwnSchemas.name("c") + " FROM pg_catalog.pg_class c"
                + " WHERE c.relnamespace IN " + OwnSchemas.OIDS + " AND c.relkind IN ('r', 'p')"
                + " AND NOT c.relispartition ORDER BY 1")) {
            while (names.next()) {
                String table = names.getString(1);
                if (!KEPT_TABLES.contains(table)) tables.add(table);
            }
        }
        return List.copyOf(tables);
    }

    private static String quoted(String table) {
        return '"' + table.replace(".", "\".\"") + '"';
    }
}
