package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReviewObservations;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissionRefusedException;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Item;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.project.dto.HostSourceReviewDTO;
import de.tum.cit.aet.hephaestus.project.dto.HostSourceReviewDTO.HostLatestReviewDTO;
import de.tum.cit.aet.hephaestus.project.dto.HostTeamDetailDTO;
import de.tum.cit.aet.hephaestus.project.dto.HostTeamDetailDTO.HostTeamItemDTO;
import de.tum.cit.aet.hephaestus.workspace.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * What an editor host's session may read of one team: {@code /workspaces/{workspaceSlug}/host/teams/{teamId}/...}.
 * The host chain has checked rule 5 for the session, the team and the slug of its workspace before a handler runs.
 */
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/host/teams")
@Tag(name = "Host")
@SecurityRequirement(name = "hostSession")
@RequiredArgsConstructor
public class WorkspaceHostTeamController {

    private final ProjectTeamRepository teams;
    private final TeamSubmissions submissions;
    private final TeamReviewObservations reviews;

    @GetMapping("/{teamId}")
    @Operation(
            operationId = "getHostTeam",
            summary = "Read one team project of this session, with its items",
            description = "Each item has its newest version and its latest review that the member may read."
                    + " Answers like an unknown team when the session's account is not a current member of the team"
                    + " and of its workspace, the team is removed, or the path names another slug than the current one"
                    + " of the team's workspace.")
    @ApiResponse(responseCode = "200", description = "The team project and its items", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "401",
            description = "The session is not valid (grant-invalid)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "No such team for this account (unknown-team)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "This account read its teams and reviews too often. Retry-After says when to read again.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public HostTeamDetailDTO read(
            @AuthenticationPrincipal HostSessionPrincipal session,
            WorkspaceContext workspace,
            @PathVariable UUID teamId) {
        var scope = Objects.requireNonNull(session.team(), "the host chain resolves the team of this path");
        // A team that went away since the chain checked it answers like an unknown team.
        String name = teams.findStandingName(workspace.id(), scope.teamId())
                .orElseThrow(
                        () -> new TeamSubmissionRefusedException(TeamSubmissionRefusedException.Reason.UNAVAILABLE));
        // The items' read checks the membership again, as a submission does.
        var items = submissions.items(new Sender(workspace.id(), scope.teamId(), session.accountId()));
        var latest = reviews.latest(
                workspace.id(),
                scope.teamId(),
                session.accountId(),
                items.stream()
                        .limit(HostTeamDetailDTO.REVIEWED_ITEMS)
                        .map(Item::itemId)
                        .toList());
        return new HostTeamDetailDTO(
                scope.teamId(),
                name,
                workspace.slug(),
                workspace.displayName(),
                items.stream()
                        .map(item -> HostTeamItemDTO.from(item, latest.get(item.itemId())))
                        .toList());
    }

    @GetMapping("/{teamId}/latest-review")
    @Operation(
            operationId = "getHostSourceReview",
            summary = "Find the latest review of the item that a source key went to",
            description = "The editor made the key for one submission and keeps it on the captured node. Of this team's"
                    + " item with an available version that carried the key, the latest review that the team read"
                    + " names. The answer has no review for an unknown key, a key of another team or workspace, and a"
                    + " review that the account may not read. A plugin asks its teams in turn.")
    @ApiResponse(responseCode = "200", description = "The latest review, if any", useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "401",
            description = "The session is not valid (grant-invalid)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "No such team for this account (unknown-team)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "This account read its teams and reviews too often. Retry-After says when to read again.",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    public HostSourceReviewDTO latestReview(
            @AuthenticationPrincipal HostSessionPrincipal session,
            WorkspaceContext workspace,
            @PathVariable UUID teamId,
            @Parameter(description = "The key that the submission carried") @RequestParam UUID source) {
        var scope = Objects.requireNonNull(session.team(), "the host chain resolves the team of this path");
        // The items' read checks the membership again, and leaves out the items that the member may not read.
        var items =
                submissions.itemsWithSource(new Sender(workspace.id(), scope.teamId(), session.accountId()), source);
        var latest = reviews.latest(
                workspace.id(),
                scope.teamId(),
                session.accountId(),
                items.stream().map(Item::itemId).toList());
        // Items come newest submission first, so a key that a client sent twice answers its newest item.
        for (var item : items) {
            var review = latest.get(item.itemId());
            if (review != null)
                return new HostSourceReviewDTO(
                        new HostLatestReviewDTO(item.itemId(), review.reviewId(), review.requestedAt()));
        }
        return new HostSourceReviewDTO(null);
    }
}
