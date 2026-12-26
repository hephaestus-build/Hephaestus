package de.tum.cit.aet.hephaestus.workflows.usage;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AdminAction;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workflows.catalog.InstanceLlmSettingsService;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sets the shared-model budget that a new workspace starts with. The workspace factory copies it when it creates a
 * workspace, so a change never reaches an existing workspace.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("The default belongs to the instance; it reaches a workspace only when that workspace is created")
public class NewWorkspaceBudgetService {
    private final InstanceLlmSettingsService settings;
    private final AuditLog audit;

    @Transactional(readOnly = true)
    public NewWorkspaceBudgetDTO get() {
        return NewWorkspaceBudgetDTO.from(settings.get());
    }

    /** {@code amountUsd} is the limit, or {@code null} for no limit, as a person's choice. */
    @Transactional
    public NewWorkspaceBudgetDTO choose(@Nullable BigDecimal amountUsd) {
        return replace(amountUsd, amountUsd == null);
    }

    /** Without a default, nobody has chosen the shared-model budget of a new workspace. */
    @Transactional
    public NewWorkspaceBudgetDTO clear() {
        return replace(null, false);
    }

    private NewWorkspaceBudgetDTO replace(@Nullable BigDecimal amountUsd, boolean unlimited) {
        var saved = settings.setNewWorkspaceBudget(amountUsd, unlimited);
        if (!audit.adminAction(new AdminAction.NewWorkspaceBudgetChanged(amountUsd, unlimited))) {
            throw new IllegalStateException("The audit event of a new-workspace budget change could not be recorded");
        }
        return NewWorkspaceBudgetDTO.from(saved);
    }
}
