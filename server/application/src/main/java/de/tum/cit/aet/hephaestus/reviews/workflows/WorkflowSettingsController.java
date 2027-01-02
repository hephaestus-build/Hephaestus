package de.tum.cit.aet.hephaestus.reviews.workflows;

import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.workflows.dto.ChangeWorkflowSettingDTO;
import de.tum.cit.aet.hephaestus.reviews.workflows.dto.CheckAgainstPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.workflows.dto.WorkflowSettingDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/workflows")
@Tag(name = "Review workflows", description = "Which workflows review the work of the workspace")
@RequiredArgsConstructor
public class WorkflowSettingsController {
    private final WorkflowSettings settings;

    @GetMapping
    @RequireAtLeastWorkspaceAdmin
    @Operation(operationId = "listWorkflowSettings", summary = "List the workflows and the events that start them")
    public List<WorkflowSettingDTO> list(WorkspaceContext workspace) {
        return settings.all(workspace.id());
    }

    @PutMapping("/from-practices/{practiceKey}")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "REVIEW_WORKFLOW")
    @Operation(
            operationId = "checkWorkAgainstPractice",
            summary = "Check work against a practice of the workspace",
            description =
                    "Makes the workflow that asks whether work of this kind follows the practice, and turns it on."
                            + " It gets a new version with each version of the practice. Asked again, it takes back what an admin"
                            + " edited by hand.")
    public WorkflowSettingDTO checkAgainst(
            WorkspaceContext workspace,
            @PathVariable String practiceKey,
            @RequestBody @Valid CheckAgainstPracticeDTO request) {
        return settings.checkAgainst(workspace.id(), practiceKey, request.itemKind());
    }

    @PatchMapping("/{workflowKey}")
    @RequireAtLeastWorkspaceAdmin
    @Audited(ledger = AuditLedger.CONFIG_AUDIT, type = "REVIEW_WORKFLOW")
    @Operation(
            operationId = "changeWorkflowSetting",
            summary = "Turn a workflow or its events on or off",
            description = "A review that was asked for before goes on. A workflow that is on again does not catch up"
                    + " the work from the time when it was off.")
    public WorkflowSettingDTO change(
            WorkspaceContext workspace,
            @PathVariable String workflowKey,
            @RequestBody @Valid ChangeWorkflowSettingDTO change) {
        return settings.change(workspace.id(), workflowKey, change);
    }
}
