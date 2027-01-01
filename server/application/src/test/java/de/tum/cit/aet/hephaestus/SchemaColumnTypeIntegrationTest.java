package de.tum.cit.aet.hephaestus;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.OwnSchemas;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/* Column type rules for the migrated schema. */
class SchemaColumnTypeIntegrationTest extends BaseIntegrationTest {

    /*
     * A timestamp without a time zone means what the reading session's time zone says, and the server's JVM runs in
     * Europe/Berlin. Liquibase and ShedLock own their tables.
     */
    private static final String TIMESTAMPS_WITHOUT_TIME_ZONE = """
            SELECT table_schema || '.' || table_name || '.' || column_name FROM information_schema.columns
            WHERE table_schema::regnamespace::oid IN""" + OwnSchemas.OIDS + """
            AND data_type = 'timestamp without time zone'
              AND table_name NOT IN ('databasechangelog', 'databasechangeloglock', 'shedlock')
            ORDER BY 1
            """;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Test
    void shouldStoreEveryTimestampWithItsTimeZone() {
        assertThat(jdbc.queryForList(TIMESTAMPS_WITHOUT_TIME_ZONE, String.class))
                .as("Store these columns as timestamp with time zone")
                .isEmpty();
    }

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldSeedJsonObjectsInRequiredTextColumns() {
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            seedObjects();
        });
    }

    private void seedObjects() {
        // Roll back the rows and the replication setting together.
        jdbc.execute("SET LOCAL session_replication_role = 'replica'");
        var rows = new SchemaRowSeeder(jdbc);
        UUID id = UUID.randomUUID();
        String credential = id.toString();
        rows.insert("event_publication", Map.of("id", id));
        var account = Objects.requireNonNull(jdbc.queryForObject("SELECT min(id) FROM account", Long.class));
        rows.insert("passkey_challenge", Map.of("id", id, "account_id", account, "purpose", "REGISTER"));
        rows.insert("passkey_credential", Map.of("id", credential, "account_id", account));
        rows.insert("person_data_request", Map.of("id", id, "state", "ERASING"));

        assertThat(jdbc.queryForObject(
                        "SELECT jsonb_typeof(serialized_event::jsonb) FROM event_publication WHERE id = ?",
                        String.class,
                        id))
                .isEqualTo("object");
        assertThat(jdbc.queryForObject(
                        "SELECT jsonb_typeof(options_json::jsonb) FROM passkey_challenge WHERE id = ?",
                        String.class,
                        id))
                .isEqualTo("object");
        assertThat(jdbc.queryForObject(
                        "SELECT jsonb_typeof(record_json::jsonb) FROM passkey_credential WHERE id = ?",
                        String.class,
                        credential))
                .isEqualTo("object");
        assertThat(jdbc.queryForObject("""
                        SELECT jsonb_typeof(completed_json::jsonb) || ':' || jsonb_typeof(counts_json::jsonb)
                        FROM person_data_request WHERE id = ?
                        """, String.class, id)).isEqualTo("object:object");
    }
}
