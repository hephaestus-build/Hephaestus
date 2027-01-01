package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudget;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetRepository;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService;
import de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionWaits;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class OrganizationLlmBudgets {
    private final LlmBudgetRepository budgets;
    private final AuditLog audit;
    private final ApplicationEventPublisher events;

    @Transactional(readOnly = true)
    public OrganizationLlmBudgetDTO get() {
        return read();
    }

    /** @param amount {@code null} removes the organization's own limit */
    @Transactional
    public OrganizationLlmBudgetDTO choose(@Nullable BigDecimal amount) {
        budgets.chooseOrganization(amount);
        if (!audit.adminAction(new AdminAction.OrganizationBudgetChanged(amount)))
            throw new IllegalStateException("Could not record the organization budget change");
        events.publishEvent(new SessionWaits.BudgetChanged());
        return read();
    }

    private OrganizationLlmBudgetDTO read() {
        var balance = budgets.organizationBalance(null).orElse(LlmBudget.Balance.empty("ORGANIZATION"));
        return new OrganizationLlmBudgetDTO(
                balance.monthlyUsd(),
                balance.confirmedUsd(),
                new LlmUnmeasuredUsageDTO(balance.unmeasuredCalls(), balance.upperBoundUsd()),
                balance.unknown(),
                balance.blocked(),
                LlmBudgetService.MonthWindow.of(YearMonth.now(ZoneOffset.UTC)).to());
    }
}
