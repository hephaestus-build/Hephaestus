package de.tum.cit.aet.hephaestus.testconfig;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Inserts a row into a physical table by asking the database what the table requires: every writable
 * NOT NULL column without a default that the caller did not supply is filled with a type-appropriate dummy,
 * sized to the column. A schema test seeding through this keeps working when a table it does not
 * care about gains a column.
 *
 * <p>Foreign keys are not resolved, so callers seed under {@code session_replication_role =
 * 'replica'} — the Testcontainers role is a superuser and may set it.
 */
public final class SchemaRowSeeder {

    private final JdbcTemplate jdbcTemplate;

    public SchemaRowSeeder(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** @param table with its schema, unless that is {@code public} */
    public void insert(String table, Map<String, ?> overrides) {
        int point = table.indexOf('.');
        List<Map<String, @Nullable Object>> columns = jdbcTemplate.queryForList(
                "SELECT column_name, CASE data_type WHEN 'ARRAY' THEN udt_name ELSE data_type END AS data_type, is_nullable, column_default, is_identity, character_maximum_length "
                        + "FROM information_schema.columns WHERE table_schema = ? AND table_name = ?"
                        + " AND is_generated = 'NEVER'",
                point < 0 ? "public" : table.substring(0, point),
                table.substring(point + 1));

        Map<String, Object> values = new LinkedHashMap<>(overrides);
        Map<String, String> dataTypes = new HashMap<>();
        for (Map<String, @Nullable Object> column : columns) {
            String name = String.valueOf(column.get("column_name"));
            String dataType = String.valueOf(column.get("data_type"));
            dataTypes.put(name, dataType);
            boolean supplied = values.containsKey(name);
            // PostgreSQL reports no default for an identity column. A fixed ID there is one that its sequence still
            // gives.
            boolean optional = "YES".equals(column.get("is_nullable"))
                    || "YES".equals(column.get("is_identity"))
                    || column.get("column_default") != null;
            if (supplied || optional) {
                continue;
            }
            values.put(name, dummyFor(table, dataType, name, (Integer) column.get("character_maximum_length")));
        }

        String placeholders = values.keySet().stream()
                .map(name -> switch (dataTypes.getOrDefault(name, "")) {
                    case "json" -> "?::json";
                    case "jsonb" -> "?::jsonb";
                    case "_text" -> "?::text[]";
                    default -> "?";
                })
                .reduce((left, right) -> left + ", " + right)
                .orElseThrow(() -> new IllegalArgumentException("Nothing to insert into " + table));
        jdbcTemplate.update(
                "INSERT INTO \"" + table.replace(".", "\".\"") + "\" (" + String.join(", ", values.keySet())
                        + ") VALUES (" + placeholders + ")",
                values.values().toArray());
    }

    /** Type-appropriate dummy for a NOT NULL column the caller does not otherwise care about. */
    private static Object dummyFor(String table, String dataType, String columnName, @Nullable Integer maximumLength) {
        // These text columns store event, passkey, and erasure objects. Their indexes do not require unique JSON.
        switch (table + "." + columnName) {
            case "event_publication.serialized_event",
                    "passkey_challenge.options_json",
                    "passkey_credential.record_json",
                    "person_data_request.completed_json",
                    "person_data_request.counts_json" -> {
                return "{}";
            }
            default -> {}
        }

        return switch (dataType) {
            case "uuid" -> UUID.randomUUID();
            case "bigint", "integer", "smallint" -> 1L;
            case "real", "double precision", "numeric" -> 0.0;
            case "boolean" -> false;
            case "bytea" -> new byte[] {1};
            case "jsonb", "json", "_text" -> "{}";
            case "timestamp with time zone", "timestamp without time zone" -> Timestamp.from(Instant.now());
            // Unique, so a UNIQUE NOT NULL column does not collide across seeded rows, and within the
            // column's own width, so a narrow VARCHAR does not reject the filler.
            default -> {
                String readable = "seed-" + columnName + "-" + UUID.randomUUID();
                yield maximumLength == null || maximumLength >= readable.length()
                        ? readable
                        : UUID.randomUUID().toString().replace("-", "").substring(0, Math.min(32, maximumLength));
            }
        };
    }
}
