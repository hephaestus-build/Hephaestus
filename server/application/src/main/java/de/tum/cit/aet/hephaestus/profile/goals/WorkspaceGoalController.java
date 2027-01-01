package de.tum.cit.aet.hephaestus.profile.goals;

import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.AddLearningGoalDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.SaveLearningGoalDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileDTO.LearningGoalDTO;
import de.tum.cit.aet.hephaestus.profile.Profiles;
import io.swagger.v3.oas.annotations.Operation;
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
@RequestMapping("/profile/goals")
@Tag(name = "Account")
@PreAuthorize("@workspaceSecure.isMember()")
public class WorkspaceGoalController {
    private final Profiles profiles;

    @GetMapping
    @Operation(
            operationId = "listWorkspaceGoals",
            summary = "List what you work on in this workspace",
            description =
                    "Your goals that you tied to a competency of this workspace, and your goals for every workspace. A goal stays"
                            + " in its workspace when the competency is deleted.")
    public List<LearningGoalDTO> goals(WorkspaceContext ctx) {
        return profiles.goalsIn(ctx.id());
    }

    @PostMapping
    @Operation(
            operationId = "addWorkspaceGoal",
            summary = "Put a competency or a goal in focus",
            description = "The same goal again adds no second active one. A competency has one active goal.")
    public List<LearningGoalDTO> add(WorkspaceContext ctx, @Valid @RequestBody AddLearningGoalDTO goal) {
        profiles.saveNewGoal(ctx.id(), goal);
        return profiles.goalsIn(ctx.id());
    }

    @PutMapping("/{id}")
    @Operation(
            operationId = "saveWorkspaceGoal",
            summary = "Save what you work on",
            description = "A change of the state alone keeps the words and the competency.")
    public List<LearningGoalDTO> save(
            WorkspaceContext ctx, @PathVariable UUID id, @Valid @RequestBody SaveLearningGoalDTO goal) {
        profiles.saveGoal(ctx.id(), id, goal);
        return profiles.goalsIn(ctx.id());
    }
}
