package de.tum.cit.aet.hephaestus.testconfig;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Copies a row that the seeders wrote and gives the copy fixed values, so that a test knows each id of its rows. Triggers
 * and foreign keys are off for the rest of the caller's transaction, which rolls back.
 */
public final class CopiedRows {
    private final JdbcClient jdbc;

    public CopiedRows(JdbcClient jdbc) {
        this.jdbc = jdbc;
        jdbc.sql("SET LOCAL session_replication_role = replica").update();
    }

    /** Copies the only row of {@code table} whose columns have the values of {@code row}, with {@code changed} in it. */
    public void copy(String table, Map<String, ?> row, Map<String, ?> changed) {
        List<@Nullable String> columns = jdbc.sql(
                        "SELECT column_name FROM information_schema.columns WHERE table_schema = current_schema()"
                                + " AND table_name = ? AND is_generated = 'NEVER' ORDER BY ordinal_position")
                .param(table)
                .query(String.class)
                .list();
        String names = String.join(", ", columns);
        int copied = jdbc.sql("INSERT INTO " + table + " (" + names + ") OVERRIDING SYSTEM VALUE SELECT " + names
                        + " FROM jsonb_populate_record(CAST(NULL AS " + table + "), (SELECT to_jsonb(source) FROM "
                        + table
                        + " source WHERE to_jsonb(source) @> CAST(:row AS jsonb)) || CAST(:changed AS jsonb))")
                .param("row", JsonMapper.shared().writeValueAsString(row))
                .param("changed", JsonMapper.shared().writeValueAsString(changed))
                .update();
        if (copied != 1) throw new IllegalStateException("No single row of " + table + " has " + row);
    }
}
