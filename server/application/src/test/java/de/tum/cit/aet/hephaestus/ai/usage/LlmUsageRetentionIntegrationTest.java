package de.tum.cit.aet.hephaestus.ai.usage;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageAdminService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageService;
import de.tum.cit.aet.hephaestus.ai.models.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

@Tag("integration")
class LlmUsageRetentionIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private LlmUsageEventRepository repository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private LedgerPlaces places;

    @Autowired
    private LlmUsageService reports;

    @Autowired
    private LlmUsageAdminService adminReports;

    @Test
    void deletesOnlyEventsBeforeTheCutoffAcrossWorkspaces() {
        Instant cutoff = Instant.parse("2026-01-01T00:00:00Z");
        Workspace first = workspace("usage-retention-first");
        Workspace second = workspace("usage-retention-second");
        LlmUsageEvent expiredFirst = event(first, cutoff.minusSeconds(1));
        LlmUsageEvent atCutoff = event(first, cutoff);
        LlmUsageEvent afterCutoff = event(first, cutoff.plusSeconds(1));
        LlmUsageEvent expiredSecond = event(second, cutoff.minusSeconds(1));
        LedgerCaller.save(repository, expiredFirst, atCutoff, afterCutoff, expiredSecond);

        assertThat(deleteExpired(cutoff, 500)).isEqualTo(2);

        assertThat(LedgerCaller.stored(
                        repository, first.getId(), expiredFirst.getId(), atCutoff.getId(), afterCutoff.getId()))
                .containsExactlyInAnyOrder(atCutoff.getId(), afterCutoff.getId());
        assertThat(LedgerCaller.stored(repository, second.getId(), expiredSecond.getId()))
                .isEmpty();
    }

    @Test
    void keepsOnlyCurrentMonthInstanceCallsWhenTheCutoffFallsWithinTheMonth() {
        Instant start =
                LlmBudgetService.MonthWindow.of(YearMonth.now(ZoneOffset.UTC)).from();
        var previous = event(null, start.minusSeconds(1));
        var current = event(null, start);
        var charged = workspace("usage-retention-installation");
        var workspaceCall = event(charged, start);
        workspaceCall.setPricingState(UsagePricingState.PRICED);
        workspaceCall.setCostUsd(BigDecimal.TEN);
        LedgerCaller.save(repository, previous, current, workspaceCall);

        deleteExpired(start.plusSeconds(1), 500);

        assertThat(LedgerCaller.stored(repository, null, previous.getId(), current.getId()))
                .containsExactly(current.getId());
        assertThat(LedgerCaller.stored(repository, charged.getId(), workspaceCall.getId()))
                .isEmpty();
        var month = YearMonth.now(ZoneOffset.UTC);
        var report = reports.getWorkspaceReport(charged.getId(), month);
        assertThat(report.byDay()).isEmpty();
        assertThat(report.instanceTotalCostUsd()).isEqualByComparingTo(BigDecimal.TEN);
        assertThat(adminReports.getOrganizationReport(month).workspaces())
                .filteredOn(row -> row.workspaceSlug().equals(charged.getWorkspaceSlug()))
                .singleElement()
                .satisfies(row -> assertThat(row.instanceTotalCostUsd()).isEqualByComparingTo(BigDecimal.TEN));
    }

    @Test
    void deletesNoMoreThanOneBatchPerCall() {
        Instant cutoff = Instant.parse("2026-01-01T00:00:00Z");
        Workspace workspace = workspace("usage-retention-batched");
        LlmUsageEvent first = event(workspace, cutoff.minusSeconds(2));
        LlmUsageEvent second = event(workspace, cutoff.minusSeconds(1));
        LedgerCaller.save(repository, first, second);

        assertThat(deleteExpired(cutoff, 1)).isEqualTo(1);

        assertThat(LedgerCaller.stored(repository, workspace.getId(), first.getId(), second.getId()))
                .hasSize(1);
    }

    private int deleteExpired(Instant cutoff, int batchSize) {
        var deleted = new AtomicInteger();
        places.visit(workspaceId -> transactionTemplate.executeWithoutResult(
                status -> deleted.addAndGet(repository.deleteExpired(workspaceId, cutoff, batchSize))));
        return deleted.get();
    }

    private Workspace workspace(String slug) {
        ProviderUser owner = persistUser(slug + "-owner");
        return createWorkspace(slug, "Usage retention", slug + "-org", AccountType.ORG, owner);
    }

    private LlmUsageEvent event(@Nullable Workspace workspace, Instant occurredAt) {
        LlmUsageEvent event = new LlmUsageEvent();
        event.setId(UUID.randomUUID());
        event.setSourceId(UUID.randomUUID());
        if (workspace == null) {
            event.setJobType("MODEL_CAPABILITY_PROBE");
            event.setSourceType(UsageSourceType.PROBE);
            event.setSettleAfter(occurredAt.plusSeconds(60));
        } else {
            event.setWorkspaceId(workspace.getId());
            event.setJobType("PRACTICE_REVIEW");
            event.setSourceType(UsageSourceType.REVIEW_JOB);
        }
        event.setOccurredAt(occurredAt);
        event.setStartedAt(event.getOccurredAt());
        return event;
    }
}
