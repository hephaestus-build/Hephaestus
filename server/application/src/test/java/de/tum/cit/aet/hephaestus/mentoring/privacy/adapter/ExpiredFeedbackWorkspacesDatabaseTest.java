package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestDatabaseCleanup;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

@Tag("database")
@ExtendWith(TestDatabaseCleanup.class)
class ExpiredFeedbackWorkspacesDatabaseTest {
    private static final Instant EXPIRED = Instant.parse("2026-01-01T00:00:00Z");

    @ParameterizedTest
    @ValueSource(strings = {"workspaces_with_expired_recurring_feedback", "workspaces_with_expired_comment_response"})
    void shouldNameOnlyTheWorkspacesOfTheBoundOrganization(String function) {
        var database = TestDatabaseCleanup.createMigratedDatabase("expired_" + function.substring(24));
        try (var source =
                new SingleConnectionDataSource(database.jdbcUrl(), database.username(), database.password(), true)) {
            var rows = new JdbcTemplate(source);
            rows.execute("SET session_replication_role = replica");
            rows.execute("""
                    INSERT INTO organization (id, host, name, first_organization) VALUES
                        (1, 'one.example.test', 'Course', true), (2, 'two.example.test', 'Course', false);
                    INSERT INTO workspace (organization_id,id,display_name,slug,status,created_at) VALUES
                        (1,101,'Team','project','ACTIVE',now()), (2,102,'Team','project','ACTIVE',now());
                    """);
            var seeder = new SchemaRowSeeder(rows);
            var at = Timestamp.from(EXPIRED);
            for (long workspace : new long[] {101, 102}) {
                seeder.insert(
                        "recurring_feedback",
                        Map.of("id", UUID.randomUUID(), "workspace_id", workspace, "prepared_at", at));
                seeder.insert(
                        "feedback_response",
                        Map.of(
                                "id",
                                UUID.randomUUID(),
                                "workspace_id",
                                workspace,
                                "comment_key",
                                "comment:1",
                                "created_at",
                                at));
            }
        }

        var app = PostgreSQLTestContainer.asApplication(database);
        try (var source = new SingleConnectionDataSource(app.jdbcUrl(), app.username(), app.password(), true)) {
            var jdbc = new JdbcTemplate(source);
            String expired = "SELECT * FROM public." + function + "(?)";
            var cutoff = Timestamp.from(EXPIRED);
            assertThat(jdbc.queryForList(expired, Long.class, cutoff)).isEmpty();
            jdbc.execute("SET hephaestus.organization_id = '1'");
            assertThat(jdbc.queryForList(expired, Long.class, cutoff)).containsExactly(101L);
            jdbc.execute("SET hephaestus.organization_id = '2'");
            assertThat(jdbc.queryForList(expired, Long.class, cutoff)).containsExactly(102L);
        }
    }
}
