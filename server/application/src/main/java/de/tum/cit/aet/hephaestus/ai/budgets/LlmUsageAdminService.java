package de.tum.cit.aet.hephaestus.ai.budgets;

import de.tum.cit.aet.hephaestus.ai.budgets.AdminLlmUsageReportDTO.InstallationBudgetChoice;
import de.tum.cit.aet.hephaestus.ai.budgets.AdminLlmUsageReportDTO.InstallationUsageDTO;
import de.tum.cit.aet.hephaestus.ai.budgets.AdminLlmUsageReportDTO.OrganizationUsageDTO;
import de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionWaits;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUnmeasuredUsageDTO;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEventRepository.OrganizationTotal;
import de.tum.cit.aet.hephaestus.ai.usage.fx.FxRateInfoDTO;
import de.tum.cit.aet.hephaestus.ai.usage.fx.FxRateLookup;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The AI cost reports of the installation and of an organization (spend totals only, no content), and the budgets that
 * their admins set.
 *
 * <p>The reports alone declare the {@link WorkspaceAgnostic} bypass, not the class: {@link #updateBudget} writes exactly
 * one workspace's row, so it stays inside the tenancy inspector.
 */
@Service
@OwnerScope.StoredOwnerOperation
public class LlmUsageAdminService {
    private final ApplicationEventPublisher events;

    private final LlmUsageEventRepository usageRepository;
    private final LlmBudgetRepository budgetRepository;
    private final WorkspaceBudgets workspaceBudgets;
    private final ActorPlaces places;
    private final AuditLog configAudit;

    /** Display-only; never an input to a cap comparison. */
    private final FxRateLookup fxRateLookup;

    public LlmUsageAdminService(
            LlmUsageEventRepository usageRepository,
            LlmBudgetRepository budgetRepository,
            WorkspaceBudgets workspaceBudgets,
            ActorPlaces places,
            AuditLog configAudit,
            FxRateLookup fxRateLookup,
            ApplicationEventPublisher events) {
        this.events = events;
        this.usageRepository = usageRepository;
        this.budgetRepository = budgetRepository;
        this.workspaceBudgets = workspaceBudgets;
        this.places = places;
        this.configAudit = configAudit;
        this.fxRateLookup = fxRateLookup;
    }

    @Transactional(readOnly = true)
    @WorkspaceAgnostic("The report adds the costs of all organizations (spend metadata only)")
    public AdminLlmUsageReportDTO getReport(YearMonth month) {
        LlmBudgetService.MonthWindow window = LlmBudgetService.MonthWindow.of(month);
        boolean isCurrentMonth = LlmUsageService.isCurrentMonth(month);
        FxRateInfoDTO fx = fxRateLookup.forMonth(month).orElse(null);
        var budget =
                budgetRepository.installationBalance(window.from()).orElse(LlmBudget.Balance.empty("INSTALLATION"));
        var totals = usageRepository.organizationTotals(month.atDay(1));
        var organizations = totals.stream()
                .filter(row -> row.organizationId() != null)
                .map(row -> new OrganizationUsageDTO(
                        Objects.requireNonNull(row.organizationId()),
                        row.confirmedUsd(),
                        new LlmUnmeasuredUsageDTO(row.unmeasuredCalls(), row.upperBoundUsd()),
                        row.unknown()))
                .toList();
        var installation = new InstallationUsageDTO(
                budget.monthlyUsd(),
                budget.origin() == null
                        ? InstallationBudgetChoice.NOT_CHOSEN
                        : InstallationBudgetChoice.valueOf(budget.origin()),
                isCurrentMonth
                        ? budget.confirmedUsd()
                        : totals.stream().map(OrganizationTotal::confirmedUsd).reduce(BigDecimal.ZERO, BigDecimal::add),
                isCurrentMonth
                        ? new LlmUnmeasuredUsageDTO(budget.unmeasuredCalls(), budget.upperBoundUsd())
                        : new LlmUnmeasuredUsageDTO(
                                totals.stream()
                                        .mapToLong(OrganizationTotal::unmeasuredCalls)
                                        .sum(),
                                totals.stream()
                                        .map(OrganizationTotal::upperBoundUsd)
                                        .reduce(BigDecimal.ZERO, BigDecimal::add)),
                isCurrentMonth ? budget.unknown() : totals.stream().anyMatch(OrganizationTotal::unknown),
                isCurrentMonth ? window.to() : null);
        return new AdminLlmUsageReportDTO(month.toString(), fx, organizations, installation);
    }

    /** Row security limits the rows to the organization of the request. */
    @Transactional(readOnly = true)
    @WorkspaceAgnostic("The report lists every workspace of one organization (spend metadata only)")
    public OrganizationLlmUsageReportDTO getOrganizationReport(YearMonth month) {
        LlmBudgetService.MonthWindow window = LlmBudgetService.MonthWindow.of(month);
        boolean isCurrentMonth = LlmUsageService.isCurrentMonth(month);
        var aggregates = new ArrayList<LlmUsageEventRepository.WorkspaceAggregate>();
        places.inOwnWorkspaces(workspace -> usageRepository
                .aggregateWorkspace(workspace, window.from(), window.to())
                .ifPresent(aggregates::add));
        return new OrganizationLlmUsageReportDTO(
                month.toString(),
                fxRateLookup.forMonth(month).orElse(null),
                aggregates.stream()
                        .sorted(Comparator.comparing(LlmUsageEventRepository.WorkspaceAggregate::getPricedTotalCostUsd)
                                .reversed())
                        .map(row -> toRollup(row, month, isCurrentMonth))
                        .toList());
    }

    @Transactional
    public void chooseInstallation(UpdateLlmBudgetRequestDTO request) {
        setInstallation(request.chosenAmountUsd(), true);
    }

    @Transactional
    public void clearInstallation() {
        setInstallation(null, false);
    }

    private void setInstallation(@Nullable BigDecimal limit, boolean chosen) {
        budgetRepository.chooseInstallation(limit, chosen ? "ADMIN" : null);
        if (!configAudit.adminAction(new AdminAction.InstallationBudgetChanged(limit, chosen && limit == null)))
            throw new IllegalStateException("Could not record the installation budget change");
        events.publishEvent(new SessionWaits.BudgetChanged());
    }

    /**
     * The service resolves the team workspace before it checks the choice.
     * A hidden or missing workspace must return 404 even when the request has no choice.
     */
    @Transactional
    public void updateBudget(String workspaceSlug, UpdateLlmBudgetRequestDTO request) {
        var change = workspaceBudgets.chooseShared(workspaceSlug, request::chosenAmountUsd);
        var amountUsd = request.monthlyBudgetUsd();
        configAudit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_INSTANCE_LLM_BUDGET,
                change.workspaceId(),
                change.workspaceId(),
                new LlmBudgetSnapshot(
                        change.previousLimit(),
                        LlmBudgetChoice.of(change.previousLimit(), change.previousUnlimitedOrigin())),
                new LlmBudgetSnapshot(amountUsd, LlmBudgetChoice.chosen(amountUsd))));
    }

    private static AdminWorkspaceLlmUsageDTO toRollup(
            LlmUsageEventRepository.WorkspaceAggregate row, YearMonth month, boolean isCurrentMonth) {
        LlmBudgetVerdict instanceVerdict = LlmBudgetService.verdictFor(
                row.getPricedTotalCostUsd().add(row.getInstanceUpperBoundUsd()),
                row.isHasUnpricedInstanceUsage(),
                row.getMonthlyBudgetUsd());
        LlmBudgetVerdict ownProviderVerdict = LlmBudgetService.verdictFor(
                row.getByoTotalCostUsd().add(row.getOwnProviderUpperBoundUsd()),
                row.isHasUnpricedByoUsage(),
                row.getByoMonthlyBudgetUsd());
        return new AdminWorkspaceLlmUsageDTO(
                row.getWorkspaceSlug(),
                row.getDisplayName(),
                row.getMonthlyBudgetUsd(),
                row.getByoMonthlyBudgetUsd(),
                LlmBudgetChoice.of(row.getMonthlyBudgetUsd(), origin(row.getInstanceUnlimitedOrigin())),
                LlmBudgetChoice.of(row.getByoMonthlyBudgetUsd(), origin(row.getOwnProviderUnlimitedOrigin())),
                row.getPricedTotalCostUsd(),
                row.getByoTotalCostUsd(),
                new LlmUnmeasuredUsageDTO(row.getInstanceUnmeasuredCalls(), row.getInstanceUpperBoundUsd()),
                new LlmUnmeasuredUsageDTO(row.getOwnProviderUnmeasuredCalls(), row.getOwnProviderUpperBoundUsd()),
                LlmUsageService.ownProviderInUse(month, row.isOwnProviderConnected(), row.isHasByoUsage()),
                row.getEvents(),
                instanceVerdict,
                ownProviderVerdict,
                isCurrentMonth && instanceVerdict != LlmBudgetVerdict.WITHIN,
                isCurrentMonth && ownProviderVerdict != LlmBudgetVerdict.WITHIN);
    }

    private static @Nullable LlmBudgetOrigin origin(@Nullable String stored) {
        return stored == null ? null : LlmBudgetOrigin.valueOf(stored);
    }

    /** The amount, or {@code null} when the choice has none. */
    public record LlmBudgetSnapshot(@Nullable BigDecimal monthlyLlmBudgetUsd, LlmBudgetChoice choice)
            implements ConfigAuditSnapshot {}
}
