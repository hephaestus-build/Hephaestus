package de.tum.cit.aet.hephaestus.testconfig;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Properties;

/**
 * Decides in which order a table stores rows, for a proof that a statement locks them in another order.
 *
 * <p>A scan of the table, without an index, meets the rows as the table stores them. The order of the inserts does not
 * decide that: PostgreSQL can give a new row the place of a deleted one. A statement that may use an index can still
 * meet them in another order, so a proof turns index scans off where PostgreSQL would choose one.
 */
public final class HeapOrder {

    private HeapOrder() {}

    /**
     * Stores the committed rows with these ids one behind the other in the default test database. It writes a row anew
     * until the row stands behind the one before it. A place that one transaction leaves stays taken until it ends, so
     * each attempt gets another place.
     */
    public static void store(String table, List<?> ids) {
        var administrator = PostgreSQLTestContainer.administrator();
        var properties = new Properties();
        properties.setProperty("user", administrator.username());
        properties.setProperty("password", administrator.password());
        // The replica role fires no ordinary trigger and no foreign key action, so a row that is written anew keeps the
        // rows that refer to it.
        properties.setProperty("options", "-c session_replication_role=replica -c lock_timeout=30s");
        try (Connection connection = DriverManager.getConnection(administrator.jdbcUrl(), properties)) {
            connection.setAutoCommit(false);
            String columns = columns(connection, table);
            try (var behind = connection.prepareStatement("SELECT later.ctid > earlier.ctid FROM " + table
                            + " earlier, " + table + " later WHERE earlier.id = ? AND later.id = ?");
                    var rewrite = connection.prepareStatement("WITH moved AS (DELETE FROM " + table
                            + " WHERE id = ? RETURNING " + columns + ") INSERT INTO " + table + "(" + columns
                            + ") OVERRIDING SYSTEM VALUE SELECT " + columns + " FROM moved")) {
                for (int next = 1; next < ids.size(); next++) {
                    while (!standsBehind(behind, ids.get(next - 1), ids.get(next))) {
                        rewrite.setObject(1, ids.get(next));
                        rewrite.executeUpdate();
                    }
                }
            }
            connection.commit();
        } catch (SQLException failure) {
            throw new IllegalStateException("Cannot order the rows of " + table, failure);
        }
    }

    private static boolean standsBehind(PreparedStatement behind, Object earlier, Object later) throws SQLException {
        behind.setObject(1, earlier);
        behind.setObject(2, later);
        try (ResultSet answer = behind.executeQuery()) {
            if (!answer.next()) throw new IllegalStateException("No committed row " + earlier + " or " + later);
            return answer.getBoolean(1);
        }
    }

    /** The columns that take a value. PostgreSQL computes a generated one again. */
    private static String columns(Connection connection, String table) throws SQLException {
        try (var question = connection.prepareStatement("""
                SELECT string_agg(quote_ident(attname), ', ' ORDER BY attnum) FROM pg_attribute
                WHERE attrelid = ?::regclass AND attnum > 0 AND NOT attisdropped AND attgenerated = ''
                """)) {
            question.setString(1, table);
            try (ResultSet answer = question.executeQuery()) {
                answer.next();
                return answer.getString(1);
            }
        }
    }
}
