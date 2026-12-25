package de.tum.cit.aet.hephaestus.agentruns.sandbox.claim;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.gateway.RunAdmission;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxDispatcher;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunsFixtures;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;

@Isolated("a running migration stops the sandboxes of every workspace")
class SandboxesInMaintenanceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private AgentRuns runs;

    @Autowired
    private AgentSandboxRepository repository;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private DataSource dataSource;

    @Test
    void shouldRequestNoSandboxWhileAMigrationRunsAndCountNoFailure() throws Exception {
        long workspace = workspaces
                .save(TestEntities.activeWorkspace("maintenance-" + UUID.randomUUID()))
                .getId();
        String subject = "review:" + UUID.randomUUID();
        transactions.executeWithoutResult(
                status -> runs.enqueue(workspace, AgentRunKind.REVIEW, AgentRunBand.BATCH, subject, null));
        var claims = new FakeSandboxClaims();
        var meters = new SimpleMeterRegistry();
        var sandboxes = SandboxOwnerFixtures.owner(
                beans,
                new AttemptTokenIssuer(AttemptKeyFixtures.keyring()),
                AgentRunsFixtures.withoutTurnCap(beans),
                claims);
        var dispatcher = new SandboxDispatcher(
                sandboxes,
                SandboxDispatcherIntegrationTest.dueRunsOf(runs, workspace),
                List.of(new SandboxDispatcherIntegrationTest.Driven(AgentRunKind.REVIEW, AgentSandboxKind.REVIEW)),
                Map.of(AgentSandboxKind.REVIEW, Integer.MAX_VALUE),
                new ReviewAttemptCustody(runs)::releaseEnded,
                RunAdmission.ALL,
                meters);

        try (var _ = RunningMigration.start(dataSource)) {
            dispatcher.dispatch();
            // A pass that read its runs just before the migration began: the request is refused before it writes.
            assertThatThrownBy(() -> sandboxes.ensure(workspace, subject, AgentSandboxKind.REVIEW))
                    .isInstanceOf(MaintenanceInProgressException.class);
            assertThat(repository.findLive(workspace, subject)).isEmpty();
            assertThat(claims.creates).as("no claim reaches Kubernetes").isEmpty();
        }
        assertThat(meters.counter("agent.sandbox.dispatch.failure").count()).isZero();

        dispatcher.dispatch();
        assertThat(repository.findLive(workspace, subject)).isPresent();
    }
}
