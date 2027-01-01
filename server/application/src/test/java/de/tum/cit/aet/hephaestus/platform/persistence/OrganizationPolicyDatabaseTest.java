package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.OwnSchemas;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

@Tag("database")
@ExtendWith(TestDatabaseCleanup.class)
class OrganizationPolicyDatabaseTest {
    @Test
    void shouldProtectEachOrganizationAccountWorkspaceAndConnectionTable() {
        var owner =
                PostgreSQLTestContainer.ownerJdbc(TestDatabaseCleanup.createMigratedDatabase("organization_tables"));
        assertThat(unprotected(owner)).isEmpty();

        owner.execute("""
                CREATE TABLE forgotten (workspace_id bigint NOT NULL);
                ALTER TABLE forgotten ENABLE ROW LEVEL SECURITY;
                CREATE POLICY too_wide ON forgotten TO hephaestus_app USING (true);
                CREATE TABLE renamed_owner (tenant bigint REFERENCES organization(id));
                DROP POLICY organization_scope ON account_export;
                CREATE POLICY bypass ON sync_job TO hephaestus_app USING (true);
                """);
        assertThat(unprotected(owner))
                .containsExactlyInAnyOrder("forgotten", "renamed_owner", "account_export", "sync_job");
    }

    private static List<String> unprotected(JdbcTemplate owner) {
        return owner.queryForList("""
                SELECT""" + OwnSchemas.name("c") + """
                FROM pg_class c
                WHERE c.relnamespace IN""" + OwnSchemas.OIDS + """
                  AND c.relkind IN ('r','p') AND NOT c.relispartition
                  AND (EXISTS (SELECT FROM pg_attribute a WHERE a.attrelid=c.oid AND NOT a.attisdropped
                        AND a.attname IN ('organization_id','account_id','workspace_id','connection_id'))
                      OR EXISTS (SELECT FROM pg_constraint k WHERE k.conrelid=c.oid AND k.contype='f'
                        AND k.confrelid IN ('organization'::regclass,'account'::regclass,
                                            'workspace'::regclass,'connection'::regclass))
                      OR c.oid IN ('provider_event_step'::regclass,'product_feedback_filing'::regclass))
                  -- These organizations are GitHub objects. The installation also has a workspace and is checked.
                  AND c.oid NOT IN ('github.issue_type'::regclass, 'github.organization_member'::regclass,
                                    'github.repository'::regclass, 'github.team'::regclass,
                                    -- The connection of a model belongs to the instance.
                                    'llm_model'::regclass,
                                    -- These singletons record the operator who last changed an instance setting.
                                    'instance_llm_settings'::regclass, 'silent_mode'::regclass)
                  AND NOT EXISTS (
                      SELECT FROM pg_policy p WHERE p.polrelid=c.oid AND c.relrowsecurity
                      AND p.polname=CASE WHEN c.oid='integration_app'::regclass THEN 'integration_app_owner'
                                         ELSE 'organization_scope' END
                      AND p.polroles=ARRAY['hephaestus_app'::regrole::oid] AND p.polcmd='*'
                      AND p.polqual IS NOT NULL AND p.polwithcheck IS NOT NULL
                      AND (NOT p.polpermissive OR NOT EXISTS (
                          SELECT FROM pg_policy other WHERE other.polrelid=c.oid AND other.oid<>p.oid
                          AND other.polpermissive)))
                """, String.class).stream()
                .map(Objects::requireNonNull)
                .toList();
    }
}
