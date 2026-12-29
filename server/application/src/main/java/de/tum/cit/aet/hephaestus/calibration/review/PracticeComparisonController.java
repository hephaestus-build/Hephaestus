package de.tum.cit.aet.hephaestus.calibration.review;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.audited.AuditExempt;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.calibration.review.dto.ComparisonDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.ComparisonMatrixDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.PositiveId;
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
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.hibernate.validator.constraints.UniqueElements;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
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

    @GetMapping("/matrix")
    @Operation(
            operationId = "getPracticeComparisonMatrix",
            summary = "Compare the latest tests of each version on selected saved cases")
    public ComparisonMatrixDTO matrix(
            WorkspaceContext workspace,
            @RequestParam String practiceId,
            @RequestParam @Size(min = 1, max = 25) @UniqueElements List<@NotNull UUID> caseRefs,
            @RequestParam @Size(min = 2, max = 5) @UniqueElements List<@NotNull String> practiceVersionIds) {
        var act = PersonAct.fromPrincipal();
        long ws = workspace.id();
        long practice = PositiveId.parse(practiceId);
        var versions = practiceVersionIds.stream().map(PositiveId::parse).toList();
        var report = comparisons.matrix(act, ws, practice, caseRefs, versions);
        return trials.matrix(ws, act.requireSelf(), practice, caseRefs, versions, report);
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
