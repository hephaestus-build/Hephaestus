package de.tum.cit.aet.hephaestus.calibration.review;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.calibration.review.dto.ComparisonDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ActiveComparisonDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ComparisonPlanDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ComparisonRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ComparisonStartedDTO;
import de.tum.cit.aet.hephaestus.reviews.review.TrialComparisons;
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
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/practice-trials/comparisons")
@Tag(name = "Practice reviews")
@RequiredArgsConstructor
@RequireAtLeastWorkspaceAdmin
public class PracticeComparisonController {
    private final TrialComparisons comparisons;
    private final PracticeTrialService trials;
    private final WorkspaceAdminAssurance assurance;

    @PostMapping("/plan")
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "A price estimate changes no work and starts no trial")
    @Operation(
            operationId = "planPracticeComparison",
            summary = "Estimate the cost of testing versions on a saved case")
    public ComparisonPlanDTO plan(WorkspaceContext workspace, @Valid @RequestBody ComparisonRequestDTO request) {
        assurance.require(true);
        return comparisons.plan(PersonAct.fromPrincipal(), workspace.id(), request);
    }

    @PostMapping
    @RateLimited(RateLimit.START_WORK)
    @AuditExempt(reason = "A comparison records its requester and changes no configuration")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(operationId = "startPracticeComparison", summary = "Test one or two versions on a saved case")
    public ComparisonStartedDTO start(
            WorkspaceContext workspace,
            @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody ComparisonRequestDTO request) {
        assurance.require(true);
        return comparisons.start(PersonAct.fromPrincipal(), workspace.id(), key, request);
    }

    @GetMapping("/active")
    @Operation(
            operationId = "getActivePracticeComparisons",
            summary = "Read the workspace’s running and queued comparison tests")
    public List<ActiveComparisonDTO> active(WorkspaceContext workspace) {
        return comparisons.active(workspace.id());
    }

    @GetMapping("/{comparisonId}")
    @Operation(operationId = "getPracticeComparison", summary = "Read your tests on the same saved work")
    public ComparisonDTO get(WorkspaceContext workspace, @PathVariable UUID comparisonId) {
        var act = PersonAct.fromPrincipal();
        var report = comparisons.report(act, workspace.id(), comparisonId);
        var tests = report.reviewIds().stream()
                .map(id -> {
                    var usage = report.usage().get(id);
                    return ComparisonDTO.Test.of(
                            trials.get(workspace.id(), id, act.requireSelf()),
                            report.models().get(id),
                            usage == null || usage.includesUpperBound() ? null : usage.costUsd());
                })
                .toList();
        return new ComparisonDTO(comparisonId, report.saved(), report.startedAt(), tests);
    }
}
