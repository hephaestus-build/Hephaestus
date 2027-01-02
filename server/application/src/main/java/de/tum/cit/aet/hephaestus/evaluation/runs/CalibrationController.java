package de.tum.cit.aet.hephaestus.evaluation.runs;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.ItemTestResultDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.audit.AuditExempt;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

@ConditionalOnServerRole
@ConditionalOnAgentRuntime
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/calibration")
@Tag(name = "Calibration")
@RequiredArgsConstructor
@RequireAtLeastWorkspaceAdmin
public class CalibrationController {
    private static final String STARTS_NO_MODEL = "reads what is stored, or stops, and starts no model";

    private final CalibrationOperations operations;
    private final TestCaseOperations testCases;
    private final ItemTests items;

    @GetMapping("/tests/{testId}")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @Operation(operationId = "getWorkflowTest", summary = "Read your test of one work item")
    public ItemTestResultDTO itemTest(WorkspaceContext workspace, @PathVariable UUID testId) {
        return items.get(workspace.id(), testId, caller());
    }

    @GetMapping("/workflows")
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(operationId = "listWorkflows", summary = "List workflows in this workspace")
    public List<CalibrationDTO.WorkflowSummaryDTO> listWorkflows(WorkspaceContext workspace) {
        return operations.listWorkflows(
                workspace.id(), PersonAct.fromPrincipal().requireSelf());
    }

    @PostMapping("/workflow")
    @RateLimitExempt(reason = STARTS_NO_MODEL)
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
    @ApiResponse(responseCode = "200", description = "Stored", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "The workflow changed since it was read. Nothing is stored")
    public CalibrationDTO.WorkflowViewDTO edit(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.EditDTO body) {
        return stored(operations.edit(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body));
    }

    @PostMapping("/setting")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "The workflow history records the decision and the admin")
    @Operation(operationId = "calibrationSetting", summary = "Change the adoption setting")
    @ApiResponse(responseCode = "200", description = "Stored", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "The workflow changed since it was read. Nothing is stored")
    public CalibrationDTO.WorkflowViewDTO setting(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.SettingDTO body) {
        return stored(
                operations.setting(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body));
    }

    @PostMapping("/adopt")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "The workflow history records the decision and the admin")
    @Operation(operationId = "calibrationAdopt", summary = "Put a workflow version in use")
    @ApiResponse(responseCode = "200", description = "Stored", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "The workflow changed since it was read. Nothing is stored")
    public CalibrationDTO.WorkflowViewDTO adopt(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.AdoptDTO body) {
        return stored(operations.adopt(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body));
    }

    private static CalibrationDTO.WorkflowViewDTO stored(CalibrationDTO.WorkflowViewDTO view) {
        if (view.state().equals("conflict"))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The workflow changed. Reload it and try again.");
        return view;
    }

    private static long caller() {
        return PersonAct.fromPrincipal().requireSelf();
    }

    @PutMapping("/test-cases/{caseId}/expectation")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "The expectation records who changed it and its revision")
    @Operation(
            operationId = "setTestCaseExpectation",
            summary = "Set what a practice must find on a test case, and why",
            description = "Send the revision that you read. If it changed since, the state is conflict,"
                    + " the answer carries the saved expectation, and nothing changed.")
    public CalibrationDTO.ExpectationSavedDTO setExpectation(
            WorkspaceContext workspace,
            @PathVariable UUID caseId,
            @Valid @RequestBody CalibrationDTO.ExpectationRequestDTO body) {
        return testCases.setExpectation(workspace.id(), caller(), caseId, body);
    }

    @PostMapping("/tests/plan")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @AuditExempt(reason = "A test estimate starts no work and changes no settings")
    @Operation(operationId = "planWorkflowTests", summary = "Estimate the cost of the selected tests")
    public CalibrationDTO.TestEstimateDTO estimate(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.RunTestsDTO body) {
        return testCases.estimate(workspace.id(), caller(), body);
    }

    @PostMapping("/tests")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "A test posts nothing and records no review result")
    @Operation(
            operationId = "runWorkflowTests",
            summary = "Run a workflow version on test cases without posting",
            description = "One test for each case and each practice that the case has an expectation for. The optional"
                    + " second version runs where it has no complete test. The same requestKey starts the same tests.")
    public CalibrationDTO.TestReportDTO runTests(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.RunTestsDTO body) {
        return testCases.runTests(workspace.id(), caller(), body);
    }

    @GetMapping("/tests")
    @RateLimitExempt(reason = STARTS_NO_MODEL)
    @AuditExempt(reason = "A read of tests changes nothing")
    @Operation(
            operationId = "getWorkflowTestReport",
            summary = "Read what the newest tests found beside each expected answer")
    public CalibrationDTO.TestReportDTO testReport(
            WorkspaceContext workspace,
            @RequestParam String workflow,
            @RequestParam String version,
            @RequestParam(required = false) @Nullable String compareWith,
            @RequestParam(required = false) @Nullable List<UUID> cases) {
        return testCases.testReport(
                workspace.id(),
                caller(),
                new CalibrationDTO.TestReportRequestDTO(
                        workflow, version, compareWith, cases == null ? List.of() : cases));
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
    @RateLimitExempt(reason = STARTS_NO_MODEL)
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
    @RateLimitExempt(reason = STARTS_NO_MODEL)
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(operationId = "calibrationReport", summary = "Inspect your trial")
    public CalibrationDTO.TrialViewDTO report(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.ReportDTO body) {
        return operations.report(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }

    @PostMapping("/open")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(operationId = "calibrationOpen", summary = "Start a conversation about a workflow")
    public CalibrationDTO.WorkflowConversationViewDTO open(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.OpenDTO body) {
        return operations.open(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }

    @PostMapping("/conversation")
    @RateLimitExempt(reason = STARTS_NO_MODEL)
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(operationId = "workflowConversation", summary = "Read your conversation")
    public CalibrationDTO.WorkflowConversationViewDTO conversation(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.WorkflowConversationRefDTO body) {
        return operations.conversation(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }

    @PostMapping("/steer")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(operationId = "calibrationSteer", summary = "Send an instruction")
    public CalibrationDTO.WorkflowConversationViewDTO steer(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.SteerDTO body) {
        return operations.steer(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }

    @PostMapping("/stop")
    @RateLimitExempt(reason = STARTS_NO_MODEL)
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(operationId = "calibrationStop", summary = "Stop this conversation and its trials")
    public CalibrationDTO.WorkflowConversationViewDTO stop(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.WorkflowConversationRefDTO body) {
        return operations.stop(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }

    @PostMapping("/resume")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "Private calibration work changes no workspace settings")
    @Operation(operationId = "calibrationResume", summary = "Resume this conversation")
    public CalibrationDTO.WorkflowConversationViewDTO resume(
            WorkspaceContext workspace, @Valid @RequestBody CalibrationDTO.WorkflowConversationRefDTO body) {
        return operations.resume(workspace.id(), PersonAct.fromPrincipal().requireSelf(), body);
    }
}
