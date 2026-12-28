package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.mentor.conversation.dto.TeamDiscussionDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * The discussion of a team review, for the current members of its team (ADR 0167 decision 3). The content audience
 * guard holds who may read, and it refuses every reader while team mentoring is off; a reader whom it refuses and a
 * review that is unknown or of another workspace get the same 404. Instance-admin elevation gives no access. A read records nothing.
 */
@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@Tag(name = "Team discussion", description = "The discussion of a team review, as its readers see it")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
@Validated
public class TeamDiscussionController {
    private final TeamDiscussionReader discussions;

    @GetMapping("/reviews/{reviewId}/discussion")
    @Operation(
            operationId = "getTeamDiscussion",
            summary = "Read the discussion of a team review",
            description = "The feedback for the review, oldest first, from the first message that the"
                    + " cursor names. A review without a discussion has no thread id and no message."
                    + " A message of Hephaestus that rests on something this reader may not read, or that is gone,"
                    + " is STALE and shows no content. Reading records nothing.")
    @ApiResponse(responseCode = "200", description = "A page of the discussion")
    @ApiResponse(
            responseCode = "404",
            description = "No review that the reader may read, or team mentoring is off in the workspace",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public TeamDiscussionDTO getTeamDiscussion(
            WorkspaceContext workspace,
            @PathVariable UUID reviewId,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return discussions.read(
                workspace.id(), reviewId, SecurityUtils.getCurrentAccountId().orElseThrow(), cursor, size);
    }
}
