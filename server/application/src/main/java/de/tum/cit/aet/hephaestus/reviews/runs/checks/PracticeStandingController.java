package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimited;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.dto.PracticeStandingDTO;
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
@RequestMapping("/practices/standings")
@Tag(name = "Practice Standings", description = "The current developer's standing in each practice")
@RequiredArgsConstructor
public class PracticeStandingController {

    private final PracticeStandingService practiceStandingService;
    private final CheckReaders readers;
    private final CurrentDeveloperLookup currentDeveloper;

    @RateLimited(RateLimit.WORK_READ)
    @GetMapping
    @Operation(
            operationId = "getOwnPracticeStandings",
            summary = "List the current developer's practice standings",
            description = "Returns each practice's standing, direction, supporting checks, and developer guidance.")
    @ApiResponse(
            responseCode = "200",
            description = "Practice standings returned",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = PracticeStandingDTO.class))))
    public ResponseEntity<List<PracticeStandingDTO>> listPracticeStandings(WorkspaceContext workspaceContext) {
        long workspaceId = workspaceContext.id();
        return ResponseEntity.ok(currentDeveloper
                .currentDeveloperId()
                .map(reader -> readers.withQuotes(
                        workspaceId, reader, access -> practiceStandingService.getStandings(workspaceId, access)))
                .orElse(List.of()));
    }
}
