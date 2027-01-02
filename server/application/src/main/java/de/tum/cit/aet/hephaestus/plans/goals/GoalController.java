package de.tum.cit.aet.hephaestus.plans.goals;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Every goal of the signed-in person, also those of a workspace that they left or that was deleted. */
@RestController
@ConditionalOnServerRole
@RequiredArgsConstructor
@RequestMapping("/user/plans/goals")
@Tag(name = "Plans")
@PreAuthorize("isAuthenticated()")
@WorkspaceAgnostic("The authenticated account owns the goals")
class GoalController {
    private final Goals goals;

    @GetMapping
    @Operation(summary = "List all your goals", operationId = "listGoals")
    List<GoalDTO> list() {
        return goals.list();
    }

    @PostMapping
    @Operation(
            summary = "Add a goal",
            description = "No workspace uses the goal until you say that it counts everywhere. The same words again add"
                    + " no second active goal. A goal with an outcome starts in its workspace.",
            operationId = "addGoal")
    List<GoalDTO> add(@Valid @RequestBody AddGoalRequestDTO goal) {
        goals.add(null, goal);
        return goals.list();
    }

    @PutMapping("/{id}")
    @Operation(
            summary = "Save a goal",
            description = "With `everywhere`, every workspace shows the goal to you and your Mentor uses it there. You"
                    + " can take that back. It works when the goal names no outcome, also after its workspace was"
                    + " deleted.",
            operationId = "saveGoal")
    @ApiResponse(responseCode = "200", description = "Saved", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "409",
            description = "The goal changed since it was read, or is not one that you can change. Nothing is stored")
    List<GoalDTO> save(@PathVariable UUID id, @Valid @RequestBody SaveGoalRequestDTO goal) {
        goals.save(null, id, goal);
        return goals.list();
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Remove a goal", operationId = "removeGoal")
    @Audited(ledger = AuditLedger.AUTH_EVENT, type = "PERSON_DATA_ERASURE_REQUESTED")
    @RequiresRecentSignIn
    @ApiResponse(responseCode = "200", description = "Removed", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "409",
            description = "The goal changed since it was read, or is not one that you can change. Nothing is stored")
    List<GoalDTO> remove(@PathVariable UUID id, @RequestParam long revision) {
        goals.remove(id, revision);
        return goals.list();
    }
}
