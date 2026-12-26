package de.tum.cit.aet.hephaestus.aimodels.usage;

import static de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageCallsIntegrationTest.PRICED;
import static de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageCallsIntegrationTest.draftRequest;
import static de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageCallsIntegrationTest.probe;
import static de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageCallsIntegrationTest.reviewCall;
import static de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageCallsIntegrationTest.unpricedProbe;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The one budget of the installation, against what the drafts and probes of the whole instance cost this month. */
@Tag("integration")
class LlmInstallationBudgetIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private LlmUsageAdminService admin;

    @Autowired
    private LlmUsageRecorder recorder;

    @Autowired
    private AgentRuns runs;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldHoldOnlyOneConcurrentDraftAndReportItsBoundApartFromMeasuredSpend() throws Exception {
        jdbc.update("INSERT INTO llm_budget VALUES ('INSTALLATION', 0.27, 'ADMIN', 0)");
        UUID probe = open(probe(null, Instant.now().plusSeconds(60)));
        transactions.executeWithoutResult(
                tx -> recorder.complete(probe, null, new LlmUsageRecorder.CallUsage(10_000, 0, 0, 0, 0, 0)));
        var workspace = leasedRun();
        open(reviewCall(workspace, workspace.epoch(), PRICED, null));
        var first = draftRequest(runs, transactions).row();
        var second = draftRequest(runs, transactions).row();
        var holder = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(recorder.openInstallation(first, recorder.lockInstallationBudget()))
                        .isPresent());
        var follower = CompletableFuture.runAsync(
                () -> transactions.executeWithoutResult(
                        tx -> assertThat(recorder.openInstallation(second, recorder.lockInstallationBudget()))
                                .isEmpty()),
                Thread::startVirtualThread);
        holder.commitAfter(
                follower, () -> assertThat(holder.blockedStatements()).anyMatch(sql -> sql.contains("llm_budget")));
        follower.get(10, TimeUnit.SECONDS);
        assertThat(jdbc.queryForList(
                        "SELECT source_id FROM llm_usage_event WHERE source_id IN (?,?) AND call_state='OPEN'",
                        UUID.class,
                        first.sourceId(),
                        second.sourceId()))
                .containsExactly(first.sourceId());
        var month = YearMonth.now(ZoneOffset.UTC);
        var report = admin.getReport(month).installation();
        assertThat(report.resetsAt())
                .isEqualTo(LlmBudgetService.MonthWindow.of(month).to());
        assertThat(admin.getReport(month.minusMonths(1)).installation().resetsAt())
                .isNull();
        assertThat(report.choice()).isEqualTo(AdminLlmUsageReportDTO.InstallationBudgetChoice.ADMIN);
        assertThat(report.monthlyBudgetUsd()).isEqualByComparingTo("0.27");
        assertThat(report.confirmedCostUsd()).isEqualByComparingTo("0.02");
        assertThat(report.unmeasured().upperBoundUsd()).isEqualByComparingTo("0.25");
        assertThat(report.unknown()).isFalse();
    }

    @Test
    void shouldRefuseABoundedDraftWhenAnEarlierProbeHasUnknownCost() {
        jdbc.update("INSERT INTO llm_budget VALUES ('INSTALLATION', 10, 'ADMIN', 0)");
        open(unpricedProbe());
        var call = draftRequest(runs, transactions).row();
        transactions.executeWithoutResult(
                tx -> assertThat(recorder.openInstallation(call, recorder.lockInstallationBudget()))
                        .isEmpty());
        assertThat(jdbc.queryForList("SELECT id FROM llm_usage_event WHERE source_id=?", call.sourceId()))
                .isEmpty();
        assertThat(admin.getReport(YearMonth.now(ZoneOffset.UTC)).installation().unknown())
                .isTrue();
    }

    private UUID open(LlmUsageRecorder.OpenCall call) {
        return Objects.requireNonNull(transactions.execute(tx -> recorder.open(call)));
    }

    private AgentRunLease leasedRun() {
        long workspaceId = createWorkspace(
                        "installation-control", "Calls", "control-org", AccountType.ORG, persistUser("control-owner"))
                .getId();
        String subject = "calls:" + UUID.randomUUID();
        return Objects.requireNonNull(transactions.execute(tx -> {
            runs.enqueue(workspaceId, AgentRunKind.REVIEW, AgentRunBand.BATCH, subject, null);
            return runs.claimSubject(workspaceId, subject, Set.of(AgentRunKind.REVIEW))
                    .orElseThrow();
        }));
    }
}
