package de.tum.cit.aet.hephaestus.ai.budgets;

import de.tum.cit.aet.hephaestus.ai.models.InstanceLlmSettingsService;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionWaits;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.math.BigDecimal;
import java.util.List;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** The workspace lock orders an edit with a purge. The budget lock orders it with a call. */
@Service
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class WorkspaceBudgets implements WorkspacePurgeContributor {
    private final ApplicationEventPublisher events;
    private final LlmBudgetRepository budgets;
    private final InstanceLlmSettingsService settings;
    private final WorkspaceSummaryQuery workspaceLocks;
    private final Workspaces workspaces;
    private final OwnerScope owners;

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    @Transactional(propagation = Propagation.MANDATORY)
    public void onWorkspaceCreated(WorkspaceCreatedEvent event) {
        owners.ofWorkspaceJob(event.workspaceId());
        var defaults = settings.get();
        var amount = defaults.getNewWorkspaceMonthlyBudgetUsd();
        budgets.choose(
                event.workspaceId(),
                "INSTANCE",
                amount,
                amount == null && defaults.isNewWorkspaceBudgetUnlimited() ? "ADMIN" : null);
        budgets.choose(event.workspaceId(), "WORKSPACE", null, null);
    }

    /** After the reviews settle their open calls and before the workspace loses its models. */
    @Override
    public int getOrder() {
        return -52;
    }

    /** A personal space is deleted under its account binding. The foreign key removes its budgets. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteWorkspaceData(Long workspaceId) {
        if (workspaces
                .find(workspaceId)
                .filter(workspace -> !workspace.personal())
                .isEmpty()) return;
        owners.ofWorkspaceJob(workspaceId);
        budgets.deleteWorkspaceBudgets(workspaceId);
    }

    public record Change(
            long workspaceId,
            @Nullable BigDecimal previousLimit,
            @Nullable LlmBudgetOrigin previousUnlimitedOrigin) {}

    @Transactional(propagation = Propagation.MANDATORY)
    public Change chooseShared(String slug, Supplier<@Nullable BigDecimal> choice) {
        var workspace = workspaceLocks
                .findTeamStateForUpdate(slug)
                .filter(w -> !WorkspaceStatus.PURGED.name().equals(w.status()))
                .orElseThrow(() -> new EntityNotFoundException("Workspace", slug));
        return update(workspace.id(), UsageFundingSource.INSTANCE, choice.get());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Change chooseOwn(long workspaceId, @Nullable BigDecimal amount) {
        var workspace = workspaceLocks
                .findStateForUpdate(workspaceId)
                .filter(w -> !WorkspaceStatus.PURGED.name().equals(w.status()))
                .orElseThrow(() -> new EntityNotFoundException("Workspace", Long.toString(workspaceId)));
        return update(workspace.id(), UsageFundingSource.WORKSPACE, amount);
    }

    private Change update(long id, UsageFundingSource source, @Nullable BigDecimal amount) {
        owners.ofWorkspaceJob(id);
        var previous = lockedBalance(id, source);
        budgets.choose(id, source.name(), amount, amount == null ? "ADMIN" : null);
        events.publishEvent(new SessionWaits.Changed(id));
        return new Change(id, previous.monthlyUsd(), previous.unlimitedOrigin());
    }

    /** Read the month after the lock wait. Even the last hold before midnight can wait until next month. */
    @Transactional(propagation = Propagation.MANDATORY)
    public LlmBudget.Balance lock(long workspaceId, UsageFundingSource source) {
        return lockedBalance(workspaceId, source);
    }

    private LlmBudget.Balance lockedBalance(long workspaceId, UsageFundingSource source) {
        String purse = source.name();
        if (budgets.lockBudget(workspaceId, purse).isEmpty()) return LlmBudget.Balance.empty(purse);
        return budgets.balance(workspaceId, purse).orElseThrow();
    }

    public record Pair(LlmBudget.Balance instance, LlmBudget.Balance own) {
        LlmBudget.Balance forSource(UsageFundingSource source) {
            return source == UsageFundingSource.INSTANCE ? instance : own;
        }
    }

    public Pair read(long workspaceId) {
        List<LlmBudget.Balance> rows = budgets.balances(workspaceId);
        return new Pair(find(rows, "INSTANCE"), find(rows, "WORKSPACE"));
    }

    /** The commit ended the binding of its transaction, so this read has a transaction and a binding of its own. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Pair readAfterCommit(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        return read(workspaceId);
    }

    private static LlmBudget.Balance find(List<LlmBudget.Balance> rows, String purse) {
        return rows.stream()
                .filter(b -> b.purse().equals(purse))
                .findFirst()
                .orElseGet(() -> LlmBudget.Balance.empty(purse));
    }
}
