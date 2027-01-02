package de.tum.cit.aet.hephaestus.plans.goals;

import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/** What the signed-in member works on in this workspace. Nobody else reads it, and no admin. */
@WorkspaceScopedController
@TeamOnly
@ConditionalOnServerRole
@RequiredArgsConstructor
@RequestMapping("/plans/goals")
@Tag(name = "Plans")
@PreAuthorize("@workspaceSecure.isMember()")
class WorkspaceGoalController {
    private final Goals goals;

    @GetMapping
    @Operation(
            operationId = "listWorkspaceGoals",
            summary = "List what you work on in this workspace",
            description = "Your goals that you or your Mentor wrote here, and those that count everywhere.")
    List<GoalDTO> list(WorkspaceContext workspace) {
        return goals.listIn(workspace.id());
    }

    @PostMapping
    @Operation(
            operationId = "addWorkspaceGoal",
            summary = "Put an outcome or a goal in focus",
            description = "The same goal again adds no second active one. An outcome has one active goal.")
    List<GoalDTO> add(WorkspaceContext workspace, @Valid @RequestBody AddGoalRequestDTO goal) {
        goals.add(workspace.id(), goal);
        return goals.listIn(workspace.id());
    }

    @PutMapping("/{id}")
    @Operation(
            operationId = "saveWorkspaceGoal",
            summary = "Save what you work on",
            description = "A change of the state alone keeps the words and the outcome.")
    @ApiResponse(responseCode = "200", description = "Saved", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "409",
            description = "The goal changed since it was read, or is not one that you can change. Nothing is stored")
    List<GoalDTO> save(WorkspaceContext workspace, @PathVariable UUID id, @Valid @RequestBody SaveGoalRequestDTO goal) {
        goals.save(workspace.id(), id, goal);
        return goals.listIn(workspace.id());
    }
}
