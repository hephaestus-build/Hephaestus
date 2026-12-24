package de.tum.cit.aet.hephaestus.aimodels.catalog;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.LlmSettingsAudit;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Loads on every runtime role, because the workspace BYO gate consumes it. {@link LlmSettingsAudit} is
 * therefore taken as an {@link ObjectProvider} — a hard dependency on its server-role-only
 * implementation would fail the context on the webhook role.
 */
@Service
@RequiredArgsConstructor
@WorkspaceAgnostic("Instance LLM settings singleton is global (app_admin-owned), not tenant-scoped")
public class InstanceLlmSettingsService {

    public static final short SINGLETON_ID = 1;

    private final InstanceLlmSettingsRepository settingsRepository;
    private final ObjectProvider<LlmSettingsAudit> llmSettingsAuditProvider;

    @Transactional(readOnly = true)
    public InstanceLlmSettings get() {
        return settingsRepository.findById(SINGLETON_ID).orElseGet(InstanceLlmSettingsService::defaults);
    }

    @Transactional
    public InstanceLlmSettings update(UpdateInstanceLlmSettingsRequestDTO request) {
        InstanceLlmSettings settings = lockedRow();

        if (request.allowedEgressHosts() != null) {
            String hosts = request.allowedEgressHosts().isBlank()
                    ? null
                    : request.allowedEgressHosts().trim();
            settings.setAllowedEgressHosts(hosts);
        }
        if (request.allowWorkspaceConnections() != null) {
            settings.setAllowWorkspaceConnections(request.allowWorkspaceConnections());
        }

        InstanceLlmSettings saved = stamped(settings);

        LlmSettingsAudit llmSettingsAudit = llmSettingsAuditProvider.getIfAvailable();
        if (llmSettingsAudit != null) {
            llmSettingsAudit.settingsChanged(saved.isAllowWorkspaceConnections());
        }
        return saved;
    }

    /** The row as it is now, locked for the rest of the caller's transaction, as every personal dispatch grant needs it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public InstanceLlmSettings lock() {
        return lockedRow();
    }

    /** Replaces the two budgets of personal conversations; {@code null} leaves them not set up. */
    @Transactional(propagation = Propagation.MANDATORY)
    public InstanceLlmSettings setPersonalBudgets(@Nullable BigDecimal shared, @Nullable BigDecimal person) {
        InstanceLlmSettings settings = lockedRow();
        settings.setPersonalMonthlyBudgetUsd(shared);
        settings.setPersonalAccountMonthlyBudgetUsd(person);
        return stamped(settings);
    }

    /**
     * Replaces the shared-model budget that a new workspace starts with: an amount, no limit when {@code unlimited}, or
     * neither. Existing workspaces keep their own budget.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public InstanceLlmSettings setNewWorkspaceBudget(@Nullable BigDecimal amountUsd, boolean unlimited) {
        if (amountUsd != null && unlimited) {
            throw new IllegalArgumentException("A default budget is an amount or no limit, not both");
        }
        InstanceLlmSettings settings = lockedRow();
        settings.setNewWorkspaceMonthlyBudgetUsd(amountUsd);
        settings.setNewWorkspaceBudgetUnlimited(unlimited);
        return stamped(settings);
    }

    private InstanceLlmSettings lockedRow() {
        return settingsRepository.findByIdForUpdate(SINGLETON_ID).orElseGet(InstanceLlmSettingsService::defaults);
    }

    private InstanceLlmSettings stamped(InstanceLlmSettings settings) {
        settings.setUpdatedAt(Instant.now());
        settings.setUpdatedByAccountId(SecurityUtils.getCurrentAccountId().orElse(null));
        return settingsRepository.save(settings);
    }

    private static InstanceLlmSettings defaults() {
        InstanceLlmSettings settings = new InstanceLlmSettings();
        settings.setId(SINGLETON_ID);
        settings.setAllowWorkspaceConnections(true);
        return settings;
    }
}
