package de.tum.cit.aet.hephaestus.calibration.review;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.calibration.review.dto.CalibrationDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/calibration")
@Tag(name = "Calibration")
@RequiredArgsConstructor
@RequireAtLeastWorkspaceAdmin
public class CalibrationController {
    private final CalibrationOperations operations;

    @GetMapping("/workflows")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(operationId = "listWorkflows", summary = "List workflows in this workspace")
    public List<CalibrationDTO.WorkflowSummaryDTO> listWorkflows(WorkspaceContext workspace) {
        return operations.listWorkflows(
                workspace.id(), PersonAct.fromPrincipal().requireSelf());
    }

    @PostMapping("/workflow")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(operationId = "calibrationWorkflow", summary = "Open the workflow and adoption history")
    public CalibrationDTO.WorkflowViewDTO workflow(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.WorkflowSelectionDTO body) {
        return operations.workflow(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }

    @PostMapping("/edit")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "The draft has immutable versions and changes no active workflow")
    @Operation(operationId = "calibrationEdit", summary = "Save a workflow draft")
    public CalibrationDTO.WorkflowViewDTO edit(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.EditDTO body) {
        return operations.edit(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }

    @PostMapping("/setting")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "The workflow history records the decision and the admin")
    @Operation(operationId = "calibrationSetting", summary = "Change the adoption setting")
    public CalibrationDTO.WorkflowViewDTO setting(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.SettingDTO body) {
        return operations.setting(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }

    @PostMapping("/adopt")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "The workflow history records the decision and the admin")
    @Operation(operationId = "calibrationAdopt", summary = "Put a workflow version in use")
    public CalibrationDTO.WorkflowViewDTO adopt(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.AdoptDTO body) {
        return operations.adopt(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }

    @PostMapping("/tryVersion")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(operationId = "calibrationTryVersion", summary = "Try a workflow without posting")
    public CalibrationDTO.TrialViewDTO tryVersion(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.TryVersionDTO body) {
        return operations.tryVersion(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }

    @GetMapping("/cases/{caseId}/reports")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(
            operationId = "listCalibrationReports",
            summary = "Open your two latest trials for this case and practice version")
    public List<CalibrationDTO.TrialViewDTO> listCalibrationReports(
            WorkspaceContext workspace, @PathVariable UUID caseId, @RequestParam String practiceVersion) {
        return operations.listCalibrationReports(
                workspace.id(), PersonAct.fromPrincipal().requireSelf(), caseId, practiceVersion);
    }

    @PostMapping("/report")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(operationId = "calibrationReport", summary = "Inspect your trial")
    public CalibrationDTO.TrialViewDTO report(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.ReportDTO body) {
        return operations.report(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }

    @PostMapping("/open")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(operationId = "calibrationOpen", summary = "Start a calibration session")
    public CalibrationDTO.CalibrationSessionViewDTO open(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.OpenDTO body) {
        return operations.open(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }

    @PostMapping("/session")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(operationId = "calibrationSession", summary = "Read your session")
    public CalibrationDTO.CalibrationSessionViewDTO session(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.SessionDTO body) {
        return operations.session(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }

    @PostMapping("/steer")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(operationId = "calibrationSteer", summary = "Send an instruction")
    public CalibrationDTO.CalibrationSessionViewDTO steer(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.SteerDTO body) {
        return operations.steer(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }

    @PostMapping("/stop")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(operationId = "calibrationStop", summary = "Stop this session and its trials")
    public CalibrationDTO.CalibrationSessionViewDTO stop(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.SessionDTO body) {
        return operations.stop(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }

    @PostMapping("/resume")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(operationId = "calibrationResume", summary = "Resume this session")
    public CalibrationDTO.CalibrationSessionViewDTO resume(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.SessionDTO body) {
        return operations.resume(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }
}
