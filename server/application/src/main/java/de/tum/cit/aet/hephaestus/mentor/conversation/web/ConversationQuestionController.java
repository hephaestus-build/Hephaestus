package de.tum.cit.aet.hephaestus.mentor.conversation.web;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

/** The developer's questions to Hephaestus in a workspace: asking, and stopping a turn. */
@ConversationRoute
@ConditionalOnProperty(name = "hephaestus.runtime.url", havingValue = "false", matchIfMissing = true)
@WorkspaceScopedController
@TeamOnly
@RequestMapping("/conversation")
@Tag(name = "Conversation", description = "The developer's conversation with Hephaestus")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
public class ConversationQuestionController {

    private final AppConversationQuestions questions;
    private final ConversationTimeline timeline;
    private final ConversationTurnService turns;
    private final ConversationRequestScope scope;

    @RateLimited(RateLimit.CONVERSATION_TURNS)
    @PostMapping("/turns")
    @Operation(
            summary = "Ask Hephaestus",
            description = "Stores the question before anything is shown and queues a turn. A question while Hephaestus "
                    + "answers waits as a follow-up. Repeating a requestId with the same text and attachments "
                    + "returns the first submission. The same requestId with other text or attachments is refused.")
    @ApiResponse(responseCode = "200", description = "The stored question and its turn")
    @ApiResponse(
            responseCode = "400",
            description =
                    "The request is not valid, such as blank text or a character that cannot be stored. Nothing is stored. "
                            + "A field that breaks a rule is named in errors.",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description =
                    "Hephaestus declines the developer (conversation-refused), too many follow-ups wait, the requestId was "
                            + "used for a message with other text or attachments, the parent cannot have a "
                            + "thread, or something attached is not available to the developer now "
                            + "(conversation-rejected)",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ConversationSubmissionDTO submitConversationTurn(
            WorkspaceContext workspace, @Valid @RequestBody ConversationTurnRequestDTO request) {
        long workspaceId = workspace.id();
        return scope.write(account -> {
            ConversationTurnService.Submission submission = questions.ask(workspaceId, account, request);
            return new ConversationSubmissionDTO(
                    timeline.turn(workspaceId, account, submission.turn().getId()),
                    timeline.question(
                            workspaceId, account, submission.question().getId()));
        });
    }

    @PatchMapping("/turns/{turnId}/status")
    @Operation(
            summary = "Stop a turn",
            description =
                    "A queued turn never runs and keeps its question. A running turn keeps what Hephaestus already "
                            + "wrote. Stopping an ended turn changes nothing. A turn asked in Slack can be stopped here.")
    public ConversationTurnDTO updateConversationTurnStatus(
            WorkspaceContext workspace,
            @PathVariable UUID turnId,
            @Valid @RequestBody ConversationTurnStatusRequestDTO request) {
        if (request.status() != ConversationTurn.Status.STOPPED) {
            throw new InvalidInputException("A turn can only be stopped.");
        }
        return scope.write(account -> {
            timeline.requireOwnedTurn(workspace.id(), account, turnId);
            turns.stop(workspace.id(), turnId);
            return timeline.turn(workspace.id(), account, turnId);
        });
    }
}
