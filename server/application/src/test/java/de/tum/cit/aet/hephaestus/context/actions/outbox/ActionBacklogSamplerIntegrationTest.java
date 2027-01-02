package de.tum.cit.aet.hephaestus.context.actions.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.notifications.delivery.email.EmailAdapter;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * The backlog gauges read PostgreSQL. Rows of other tests share the table, so a count is compared with the count before
 * this test's own action, and a time is a lower bound that this action sets.
 */
class ActionBacklogSamplerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private AgentActions actions;

    @Autowired
    private AgentActionRepository repository;

    @Autowired
    private ActionKinds kinds;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private StoredGauges gauges;

    @BeforeEach
    void createSampler() {
        gauges = GaugeFixtures.stored(meters, fixtureSql.first());
        new ActionBacklogSampler(
                repository,
                new ActionUncertainty(repository),
                kinds,
                meters,
                gauges,
                GaugeFixtures.organizations(fixtureSql.first()));
        actions = fixtureSql.asCaller(actions);
    }

    @UnboundEntryPoint
    @Test
    void shouldCountAnAdmittedActionAndHowLongItHasBeenDue() {
        gauges.sample();
        double before = admitted();
        String key = "key:" + UUID.randomUUID();
        UUID id = actions.enqueue(ActionRequest.keyedByIdempotency(
                EmailAdapter.KIND,
                null,
                "lane:" + UUID.randomUUID(),
                key,
                JsonNodeFactory.instance.objectNode().put("n", 1),
                new ActionRequest.Options(null, 3, null, null, RestoreScope.NotNeeded.INSTANCE)));
        jdbc.update("UPDATE agent_action SET next_attempt_at = now() - interval '10 minutes' WHERE id = ?", id);

        gauges.sample();

        assertThat(admitted()).isEqualTo(before + 1);
        assertThat(meters.get(CoreMetrics.ACTION_OLDEST_DUE_SECONDS)
                        .tag("kind", "EMAIL")
                        .gauge()
                        .value())
                .as("the oldest due action waited at least as long as this one")
                .isGreaterThanOrEqualTo(600);
    }

    private double admitted() {
        return meters.get(CoreMetrics.ACTION_BACKLOG)
                .tag("kind", "EMAIL")
                .tag("state", "ADMITTED")
                .gauge()
                .value();
    }

    @UnboundEntryPoint
    @Test
    void shouldCountAnActionWhoseLeaseExpiredAsDueFromTheEndOfItsLease() {
        UUID id = actions.enqueue(ActionRequest.keyedByIdempotency(
                EmailAdapter.KIND,
                null,
                "lane:" + UUID.randomUUID(),
                "key:" + UUID.randomUUID(),
                JsonNodeFactory.instance.objectNode().put("n", 1),
                new ActionRequest.Options(null, 3, null, null, RestoreScope.NotNeeded.INSTANCE)));
        // The holder's replica stopped: its claim's lease ended 20 minutes ago, and no replica took the action again.
        jdbc.update(
                "UPDATE agent_action SET state = 'EXECUTING', lease_epoch = lease_epoch + 1, attempts = attempts + 1,"
                        + " leased_until = now() - interval '20 minutes' WHERE id = ?",
                id);

        gauges.sample();

        assertThat(meters.get(CoreMetrics.ACTION_OLDEST_DUE_SECONDS)
                        .tag("kind", "EMAIL")
                        .gauge()
                        .value())
                .isGreaterThanOrEqualTo(1200);
    }

    @UnboundEntryPoint
    @Test
    void shouldMeasureADeferredActionFromItsAdmission() {
        UUID id = actions.enqueue(ActionRequest.keyedByIdempotency(
                EmailAdapter.KIND,
                null,
                "lane:" + UUID.randomUUID(),
                "key:" + UUID.randomUUID(),
                JsonNodeFactory.instance.objectNode().put("n", 1),
                new ActionRequest.Options(null, 3, null, null, RestoreScope.NotNeeded.INSTANCE)));
        // The trigger refuses a new admission time on a stored action.
        OrganizationJobs.noWorkspace()
                .run(() -> fixtureSql.write(rows -> {
                    rows.execute("SET LOCAL session_replication_role = replica");
                    rows.update(
                            "UPDATE agent_action SET created_at = now() - interval '3 days',"
                                    + " next_attempt_at = now() + interval '1 hour' WHERE id = ?",
                            id);
                }));

        gauges.sample();

        assertThat(meters.get(CoreMetrics.ACTION_OLDEST_OPEN_SECONDS)
                        .tag("kind", "EMAIL")
                        .gauge()
                        .value())
                .isGreaterThanOrEqualTo(3 * 86_400);
    }
}
