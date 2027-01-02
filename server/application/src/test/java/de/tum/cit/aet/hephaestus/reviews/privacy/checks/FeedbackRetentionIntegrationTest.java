package de.tum.cit.aet.hephaestus.reviews.privacy.checks;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TwoOrganizations;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

class FeedbackRetentionIntegrationTest extends BaseIntegrationTest {
    @UnboundEntryPoint
    @Test
    void shouldDeleteExpiredFeedbackOnlyInTheOrganizationOfThePass(@Autowired CheckRetentionService retention) {
        databaseTestUtils.cleanDatabase();
        var rows = PostgreSQLTestContainer.ownerJdbc();
        var first = fixtureSql.first();
        var second = new OrganizationContext(
                Objects.requireNonNull(rows.queryForObject(
                        "INSERT INTO organization(host,name) VALUES ('retention.example.test','Course') RETURNING id",
                        Long.class)),
                "retention.example.test",
                false);
        var setup =
                new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(rows.getDataSource())));
        setup.executeWithoutResult(status -> {
            rows.execute("SET LOCAL session_replication_role = replica");
            var seeder = new SchemaRowSeeder(rows);
            var at = Timestamp.from(Instant.parse("2020-01-01T00:00:00Z"));
            for (var organization : new OrganizationContext[] {first, second}) {
                long workspace = organization.equals(first) ? 101L : 102L;
                rows.update("""
                    INSERT INTO workspace (organization_id,id,display_name,slug,status,created_at)
                    VALUES (?,?,'Team','project','ACTIVE',now())
                    """, organization.id(), workspace);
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
        });

        var job = AopTestUtils.<CheckRetentionService>getUltimateTargetObject(retention);
        String remaining = """
                SELECT workspace_id FROM recurring_feedback
                UNION ALL SELECT workspace_id FROM feedback_response ORDER BY workspace_id
                """;
        assertThat(rows.queryForList(remaining, Long.class)).containsExactly(101L, 101L, 102L, 102L);
        ScheduledLocks.free(rows, CheckRetentionService.class, "purge");
        TwoOrganizations.visitedBy(job, first).purge();
        assertThat(rows.queryForList(remaining, Long.class)).containsExactly(102L, 102L);
        ScheduledLocks.free(rows, CheckRetentionService.class, "purge");
        TwoOrganizations.visitedBy(job, second).purge();
        assertThat(rows.queryForList(remaining, Long.class)).isEmpty();
    }
}
