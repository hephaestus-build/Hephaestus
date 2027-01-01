package de.tum.cit.aet.hephaestus.platform.persistence;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.OwnSchemas;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;

@Tag("database")
@ExtendWith(TestDatabaseCleanup.class)
class OrganizationPolicyDatabaseTest {
    private static final Map<String, String> INSTANCE_TABLES = Map.ofEntries(
            entry("databasechangelog", "Liquibase records which changes ran on the database."),
            entry("databasechangeloglock", "Liquibase serializes changes to the database."),
            entry("organization", "Host lookup precedes the selection of an organization."),
            entry("auth_rate_limit_bucket", "The installation limits requests before authentication."),
            entry("catalog_entry", "The installation supplies the practice catalogue."),
            entry("connection_public_address", "The installation publishes one callback address."),
            entry("database_restore", "A restore applies to the whole database."),
            entry("emergency_stop", "The operator can stop the installation."),
            entry("event_publication", "Spring Modulith dispatches events for all organizations."),
            entry("fx_rate", "Model costs use the same exchange rates across the installation."),
            entry("github.webhook_redelivery_position", "The redelivery job keeps the app cursor."),
            entry("instance_llm_settings", "The operator sets the model defaults."),
            entry("jwt_signing_key", "The server signs tokens for all hosts."),
            entry("llm_call_pool", "The installation shares capacity between model calls."),
            entry("llm_connection", "The operator registers model providers for the installation."),
            entry("llm_model", "The operator registers the available models."),
            entry("llm_model_price", "A price belongs to a model."),
            entry("personal_model_assignment", "The operator selects a model for each tier."),
            entry("privacy_journal_backup_horizon", "The backup horizon covers all organizations."),
            entry("privacy_journal_prune_floor", "The journal has one retention floor."),
            entry("product_feedback_destination", "The installation has one destination for product feedback."),
            entry("provenance_signing_key", "The installation signs its exports."),
            entry("provider_resource_operation", "The installation tracks remote resources after a connection ends."),
            entry("public_usage_policy", "The operator controls public pages for the installation."),
            entry("release_activation", "The installation activates one release."),
            entry("restore_barrier", "A restore holds the entire installation."),
            entry("review_history", "The installation records when review history starts."),
            entry("shedlock", "Scheduled jobs coordinate across server replicas."),
            entry("silent_mode", "The operator can pause delivery across the installation."),
            entry("system_secret", "The server protects its own keys."));

    @Test
    void eachApplicationTableHasReadAndWritePoliciesOrAnInstanceReason() {
        var owner =
                PostgreSQLTestContainer.ownerJdbc(TestDatabaseCleanup.createMigratedDatabase("organization_tables"));
        assertThat(unprotected(owner)).containsExactlyInAnyOrderElementsOf(INSTANCE_TABLES.keySet());
        assertThat(INSTANCE_TABLES.values()).allMatch(reason -> !reason.isBlank());

        owner.execute("""
                CREATE SCHEMA extra_tool;
                CREATE TABLE extra_tool.unknown (value bigint);
                CREATE TABLE forgotten (workspace_id bigint NOT NULL);
                ALTER TABLE forgotten ENABLE ROW LEVEL SECURITY;
                CREATE POLICY too_wide ON forgotten TO hephaestus_app USING (true);
                CREATE TABLE renamed_owner (tenant bigint REFERENCES organization(id));
                DROP POLICY organization_scope ON github.repository;
                DROP POLICY organization_scope ON account_export;
                CREATE POLICY bypass ON sync_job TO hephaestus_app USING (true);
                """);
        assertThat(unprotected(owner))
                .contains(
                        "extra_tool.unknown",
                        "forgotten",
                        "renamed_owner",
                        "github.repository",
                        "account_export",
                        "sync_job");
    }

    private static List<String> unprotected(JdbcTemplate owner) {
        return owner.queryForList("""
                SELECT""" + OwnSchemas.name("c") + """
                FROM pg_class c
                WHERE c.relnamespace IN""" + OwnSchemas.OIDS + """
                  AND c.relkind IN ('r','p')
                  -- The parent policy protects a partition only when direct access is closed.
                  AND (NOT c.relispartition OR has_table_privilege('hephaestus_app', c.oid, 'SELECT,INSERT,UPDATE,DELETE'))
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
