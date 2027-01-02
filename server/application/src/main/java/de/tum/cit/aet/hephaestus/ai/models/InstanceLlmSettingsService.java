package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.ai.models.InstanceLlmSettingsRepository.PersonalCaps;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The workspace BYO gate reads these settings on every runtime role. */
@Service
@RequiredArgsConstructor
@WorkspaceAgnostic("Instance LLM settings singleton is global (app_admin-owned), not tenant-scoped")
public class InstanceLlmSettingsService {

    public static final short SINGLETON_ID = 1;

    private final InstanceLlmSettingsRepository settingsRepository;
    private final AuditLog audit;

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

        audit.adminAction(new AdminAction.ModelSettingsChanged(saved.isAllowWorkspaceConnections()));
        return saved;
    }

    @Transactional(readOnly = true)
    public PersonalCaps personalCaps() {
        return currentCaps();
    }

    private PersonalCaps currentCaps() {
        return settingsRepository.personalCaps().orElse(PersonalCaps.NONE);
    }

    /** Serialize changes to the models and their limits before reading either choice. */
    @Transactional(propagation = Propagation.MANDATORY)
    public PersonalCaps lockPersonalSettings() {
        lockedRow();
        return currentCaps();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public PersonalCaps setPersonalBudgets(@Nullable BigDecimal shared, @Nullable BigDecimal person) {
        lockedRow();
        var limit = settingsRepository.lockInstallationLimit().orElse(null);
        if (limit != null
                && ((shared != null && shared.compareTo(limit) > 0) || (person != null && person.compareTo(limit) > 0)))
            throw new InvalidInputException(
                    "Choose a budget within the installation limit or ask an instance administrator to raise it.");
        settingsRepository.setPersonalCaps(shared, person);
        return new PersonalCaps(shared, person);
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
