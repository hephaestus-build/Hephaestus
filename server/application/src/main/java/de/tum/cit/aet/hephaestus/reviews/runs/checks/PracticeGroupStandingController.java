package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.dto.PracticeGroupStandingDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@PreAuthorize("@workspaceSecure.isMember()")
@RequestMapping("/practice-groups/standings")
@Tag(name = "Practice Group Standings", description = "The current developer's standing in each practice group")
@RequiredArgsConstructor
public class PracticeGroupStandingController {

    private final PracticeGroupStandingService practiceGroupStandingService;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping
    @Operation(
            operationId = "getOwnGroupStandings",
            summary = "List the current developer's practice group standings",
            description = "Returns every active practice group's standing, direction, guidance, and supporting checks.")
    @ApiResponse(
            responseCode = "200",
            description = "Practice group standings returned",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = PracticeGroupStandingDTO.class))))
    public ResponseEntity<List<PracticeGroupStandingDTO>> listPracticeGroupStandings(WorkspaceContext context) {
        return ResponseEntity.ok(practiceGroupStandingService.getGroupStandings(context.id()));
    }
}
