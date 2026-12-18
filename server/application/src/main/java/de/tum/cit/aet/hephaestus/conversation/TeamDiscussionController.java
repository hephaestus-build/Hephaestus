package de.tum.cit.aet.hephaestus.conversation;

import de.tum.cit.aet.hephaestus.conversation.dto.AskTeamQuestionRequestDTO;
import de.tum.cit.aet.hephaestus.conversation.dto.TeamDiscussionDTO;
import de.tum.cit.aet.hephaestus.conversation.dto.TeamEntryDTO;
import de.tum.cit.aet.hephaestus.core.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.SecurityUtils;
import de.tum.cit.aet.hephaestus.workspace.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceQueries;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The discussion of a team review, for the current members of its team (ADR 0167 decision 3). The content audience
 * guard holds who may read; a reader whom it refuses, a review that is unknown or of another workspace, and a read of
 * any review while team mentoring is off get the same 404. A member can still take back their own question then.
 * Instance-admin elevation gives no access. A read records nothing. The same members ask Hephaestus here.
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
    private final TeamQuestionService questions;
    private final TeamQuestionWithdrawals withdrawals;
    private final WorkspaceQueries workspaces;

    @GetMapping("/reviews/{reviewId}/discussion")
    @Operation(
            operationId = "getTeamDiscussion",
            summary = "Read the discussion of a team review",
            description = "The messages of the review's discussion, oldest first, from the first message that the"
                    + " cursor names. A review without a discussion has no thread id and no message."
                    + " A message of Hephaestus that rests on something this reader may not read, or that is gone,"
                    + " is STALE and shows no content. Reading records nothing.")
    @ApiResponse(responseCode = "200", description = "A page of the discussion")
    @ApiResponse(
            responseCode = "404",
            description = "No review that the reader may read",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public TeamDiscussionDTO getTeamDiscussion(
            WorkspaceContext workspace,
            @PathVariable UUID reviewId,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        // The discussion is there only while team mentoring is on, as team projects are. Off deletes nothing.
        if (!teamMentoring(workspace.id())) throw new EntityNotFoundException("Review", reviewId.toString());
        return discussions.read(
                workspace.id(), reviewId, SecurityUtils.getCurrentAccountId().orElseThrow(), cursor, size);
    }

    @PostMapping("/reviews/{reviewId}/discussion/questions")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(
            operationId = "askTeamQuestion",
            summary = "Ask Hephaestus about a team review",
            description = "Stores a question in the review's discussion under your name, where every current member of"
                    + " the team reads it. Hephaestus answers later in the same discussion. The same request key and"
                    + " text again answer with the stored question.")
    @ApiResponse(responseCode = "202", description = "The stored question")
    @ApiResponse(
            responseCode = "400",
            description = "The text or the request key is not valid",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "No review whose discussion you may ask in: you are not a current member of its team, its"
                    + " submitted version has ended, it has no discussion, the request key belongs to another"
                    + " question, or Hephaestus answers no team questions on this server",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "429",
            description = "Hephaestus has not answered your earlier questions to this team's discussions yet",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public TeamEntryDTO askTeamQuestion(
            WorkspaceContext workspace,
            @PathVariable UUID reviewId,
            @Valid @RequestBody AskTeamQuestionRequestDTO request) {
        return questions.ask(
                workspace.id(), reviewId, SecurityUtils.getCurrentAccountId().orElseThrow(), request);
    }

    @DeleteMapping("/reviews/{reviewId}/discussion/questions/{messageId}")
    @RecentSignInExempt(reason = "A member takes back one question of their own, as they would in a chat")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "withdrawTeamQuestion",
            summary = "Take back your question about a team review",
            description = "Removes your question's text and your name from the discussion for good, and Hephaestus's"
                    + " answer to it loses its content. The empty message keeps its place.")
    @ApiResponse(
            responseCode = "204",
            description = "The question is empty. A repeat by its author answers the same while the journal keeps the"
                    + " record of the withdrawal")
    @ApiResponse(
            responseCode = "503",
            description = "The question is empty and its recovery record is pending (journal-pending)",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "No question of yours in this discussion: you are not a current member of the review's team,"
                    + " someone else asked it, or it is empty and the journal keeps no record of your withdrawal",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public void withdrawTeamQuestion(
            WorkspaceContext workspace, @PathVariable UUID reviewId, @PathVariable UUID messageId) {
        withdrawals.withdraw(
                workspace.id(),
                reviewId,
                messageId,
                SecurityUtils.getCurrentAccountId().orElseThrow());
    }

    private boolean teamMentoring(long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .map(found -> found.features().teamMentorEnabled())
                .orElse(false);
    }
}
