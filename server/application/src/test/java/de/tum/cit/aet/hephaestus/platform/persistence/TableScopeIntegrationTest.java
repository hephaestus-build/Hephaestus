package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.OwnSchemas;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class TableScopeIntegrationTest extends BaseIntegrationTest {
    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Test
    void shouldDeclareOneScopeForEveryPhysicalTable() {
        var tables = jdbc.queryForList("""
                SELECT""" + OwnSchemas.name("c") + """
                FROM pg_class c
                WHERE c.relnamespace IN""" + OwnSchemas.OIDS + """
                AND c.relkind IN ('r', 'p') AND NOT c.relispartition
                """, String.class).stream()
                .map(Objects::requireNonNull)
                .toList();
        assertThat(TableScope.allTables().toList()).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(tables);
    }

    @Test
    void shouldRequireTheDeclaredOwnerColumns() {
        var columns = jdbc.queryForList("""
                SELECT""" + OwnSchemas.name("c") + """
                || '.' || a.attname FROM pg_class c JOIN pg_attribute a ON c.oid = a.attrelid
                WHERE c.relnamespace IN""" + OwnSchemas.OIDS + """
                AND a.attnotnull AND NOT a.attisdropped
                """, String.class);
        for (TableScope scope : TableScope.values()) {
            List<String> keys = switch (scope) {
                case INSTANCE, INSTANCE_OR_WORKSPACE -> List.of();
                case INSTANCE_WORKSPACE_OR_PERSON -> List.of();
                case WORKSPACE -> List.of("workspace_id");
                case PERSON -> List.of("account_id");
                case INSTANCE_OR_PERSON -> List.of("purpose");
            };
            for (String table : scope.tables()) {
                if (scope == TableScope.INSTANCE_WORKSPACE_OR_PERSON) {
                    assertThat(columns).contains(table + ".source_type");
                }
                for (String key : keys) {
                    assertThat(columns).contains(table + "." + key);
                }
            }
        }
    }

    /** The column may be empty for a sign-in only, so the database still refuses any other challenge without its owner. */
    @Test
    void shouldKeepTheOwnerOfEveryPasskeyChallengeThatIsNoSignIn() {
        assertThat(jdbc.queryForList("""
                SELECT pg_get_constraintdef(oid) FROM pg_constraint
                WHERE conrelid = 'public.passkey_challenge'::regclass AND contype = 'c' AND convalidated
                """, String.class))
                .singleElement()
                .asString()
                .contains("SIGN_IN", "account_id IS NULL");
    }

    @Test
    void shouldLimitMixedKeysToTheirOwnerOrAnIndependentIdentity() {
        for (String table : TableScope.INSTANCE_OR_WORKSPACE.tables()) {
            assertMixedKeys("public", table, false);
        }
        for (String table : TableScope.INSTANCE_WORKSPACE_OR_PERSON.tables()) {
            assertMixedKeys("public", table, true);
        }
    }

    // The global identities are provider deliveries, review or action identities, and opaque request links.
    // They deduplicate a single source across deliveries. A private content key must start with its owner.
    private static final Set<String> SOURCE_KEYS = Set.of(
            // Instance operations share a queue, a rate limit or a provider delivery.
            "agent_action:idempotency_key",
            "agent_action:lane_key",
            "provider_event:scope_key",
            "product_feedback:account_id,submission_minute",
            "llm_usage_event:id,workspace_id",
            // The assignment UUID identifies a run. Reassigning an account must not permit a second purchase.
            "llm_usage_event:workspace_id,source_id,runtime_call,source_attempt",
            // A call without a workspace pays from the instance. Its source UUID identifies the run.
            "llm_usage_event:source_id,runtime_call,source_attempt");

    private void assertMixedKeys(String schema, String table, boolean privateRows) {
        String relation = schema + "." + table;
        var keys = jdbc.queryForList("""
                SELECT string_agg(pg_get_indexdef(i.indexrelid, k, true), ',' ORDER BY k)
                FROM pg_index i CROSS JOIN LATERAL generate_series(1, i.indnkeyatts) k
                WHERE i.indrelid = to_regclass(?) AND i.indisunique AND NOT i.indisprimary
                GROUP BY i.indexrelid
                """, String.class, relation);
        assertThat(keys).as("%s unique keys", table).allSatisfy(raw -> {
            String key = Objects.requireNonNull(raw);
            // A payer funds a call. Payment never grants access to the request.
            // The organization of a workspace may stand before it: it narrows the key and never replaces the owner.
            String owned = key.startsWith("organization_id,") ? key.substring("organization_id,".length()) : key;
            boolean ownerFirst = owned.startsWith(privateRows ? "account_id," : "workspace_id,");
            assertThat(ownerFirst || SOURCE_KEYS.contains(table + ":" + owned))
                    .as("%s unique key %s must include the owner", table, key)
                    .isTrue();
        });

        if (!Set.of("provider_event", "config_audit_event").contains(table)) {
            assertThat(jdbc.queryForObject("""
                    SELECT EXISTS (
                        SELECT FROM pg_index i JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = i.indkey[0]
                        WHERE i.indrelid = to_regclass(?) AND i.indisprimary AND a.atttypid = 'uuid'::regtype
                          AND a.attidentity = '' AND NOT a.atthasdef
                    )
                    """, Boolean.class, relation))
                    .as("%s opaque identity", table)
                    .isTrue();
        }

        if (!privateRows) {
            // A report must go through draft cleanup before either owner can be deleted.
            if (relation.equals("public.product_feedback")) {
                var owners = jdbc.queryForList("""
                        SELECT pg_get_constraintdef(oid) FROM pg_constraint
                        WHERE conrelid = to_regclass(?) AND contype = 'f' AND confdeltype NOT IN ('c','n')
                        """, String.class, relation);
                assertThat(owners)
                        .containsExactlyInAnyOrder(
                                "FOREIGN KEY (account_id) REFERENCES account(id) ON DELETE RESTRICT",
                                "FOREIGN KEY (workspace_id) REFERENCES workspace(id) ON DELETE RESTRICT");
                return;
            }
            // The queue and audit rows predate private runs. Only these shared references can block deletion.
            // The erasure of an organization removes its rows itself, so its reference may stand in the way. It deletes
            // the provider events before their servers.
            var blocking = jdbc.queryForList("""
                    SELECT conname FROM pg_constraint WHERE conrelid = to_regclass(?) AND contype = 'f'
                        AND confdeltype NOT IN ('c','n') AND confrelid <> 'public.organization'::regclass
                    """, String.class, relation);
            assertThat(blocking)
                    .as("%s shared references", table)
                    .isSubsetOf("sfk_config_audit_event_workspace_id", "fk_provider_event_server");
            return;
        }

        var links = jdbc.queryForList("""
                SELECT c.conname FROM pg_constraint c
                WHERE c.conrelid = to_regclass(?) AND c.contype = 'f'
                  AND c.confdeltype NOT IN ('c','n') AND c.confrelid <> 'public.organization'::regclass
                """, String.class, relation);
        assertThat(links)
                .as("%s foreign keys must preserve the owner or clear on delete", table)
                .isEmpty();
    }

    @Test
    void shouldRejectAnUnscopedUniqueKeyOrARestrictiveSharedReference() {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.execute("CREATE SCHEMA key_fixture");
        try {
            owner.execute("""
                    GRANT USAGE ON SCHEMA key_fixture TO hephaestus_app;
                    CREATE TABLE key_fixture.shared (id bigint PRIMARY KEY);
                    CREATE TABLE key_fixture.private_row (id uuid PRIMARY KEY, detail text UNIQUE, shared_id bigint
                        REFERENCES key_fixture.shared(id))
                    """);
            assertThatThrownBy(() -> assertMixedKeys("key_fixture", "private_row", true))
                    .isInstanceOf(AssertionError.class)
                    .hasMessageContaining("unique key");
            owner.execute("ALTER TABLE key_fixture.private_row DROP CONSTRAINT private_row_detail_key");
            assertThatThrownBy(() -> assertMixedKeys("key_fixture", "private_row", true))
                    .isInstanceOf(AssertionError.class)
                    .hasMessageContaining("foreign keys");
        } finally {
            owner.execute("DROP SCHEMA key_fixture CASCADE");
        }
    }
}
