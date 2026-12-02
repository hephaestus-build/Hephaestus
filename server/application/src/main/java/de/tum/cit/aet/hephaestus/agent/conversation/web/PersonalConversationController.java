package de.tum.cit.aet.hephaestus.agent.conversation.web;

import de.tum.cit.aet.hephaestus.conversation.ConversationDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurnDTO;
import de.tum.cit.aet.hephaestus.core.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.web.CursorPageDTO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * The person's own conversation with Hephaestus, with no workspace (B10-B11-CONTRACT.md § 1). It takes the same shapes
 * as the workspace conversation. Wire preview: B10 and B11 implement these routes on the mentor runtime.
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/user/conversation")
@Tag(name = "Conversation", description = "The developer's conversation with Hephaestus")
@PreAuthorize("isAuthenticated()")
@WorkspaceAgnostic("The person's own conversation belongs to the authenticated account")
public class PersonalConversationController {

    @PostMapping("/turns")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(
            summary = "Ask Hephaestus in your own conversation",
            description = "Stores the question before anything is shown and opens one request. Repeating a requestId "
                    + "returns the first submission. Anchors are not accepted here in 1.0.")
    @ApiResponse(responseCode = "202", description = "The stored question and its request")
    @ApiResponse(
            responseCode = "409",
            description = "Hephaestus declines the person (conversation-refused), or the question is rejected "
                    + "(conversation-rejected): an anchor, too many follow-ups, a reused requestId or a parent that "
                    + "cannot have a thread",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "Hephaestus is busy with this conversation (conversation-busy); retry after Retry-After",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ConversationSubmissionDTO submitPersonalConversationTurn(
            @Valid @RequestBody ConversationTurnRequestDTO request) {
        throw notYet();
    }

    @GetMapping
    @Operation(
            summary = "Your own conversation: what runs now, its threads and how far it reached",
            description = "An account that never asked gets the empty conversation, with no id. This conversation has "
                    + "no read marker in 1.0, so lastReadAt is absent.")
    public ConversationDTO getPersonalConversation() {
        throw notYet();
    }

    @GetMapping("/entries")
    @Operation(summary = "A page of top-level messages, oldest first; pass nextCursor as cursor for older ones")
    public CursorPageDTO<ConversationEntryDTO> listPersonalConversationEntries(
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "" + ConversationTimeline.DEFAULT_PAGE) int size) {
        throw notYet();
    }

    @GetMapping("/turns/{turnId}")
    @Operation(summary = "One request of your own conversation, with its status")
    @ApiResponse(responseCode = "200", description = "The request and its status")
    @ApiResponse(
            responseCode = "404",
            description = "No request of the person has this id",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ConversationTurnDTO getPersonalConversationTurn(@PathVariable UUID turnId) {
        throw notYet();
    }

    @PatchMapping("/turns/{turnId}/status")
    @Operation(
            summary = "Stop a request of your own conversation",
            description = "A queued request never runs and keeps its question. A running one keeps what Hephaestus "
                    + "already wrote. Stopping an ended request changes nothing.")
    public ConversationTurnDTO updatePersonalConversationTurnStatus(
            @PathVariable UUID turnId, @Valid @RequestBody ConversationTurnStatusRequestDTO request) {
        throw notYet();
    }

    @PutMapping("/entries/{entryId}/vote")
    @Operation(summary = "Rate one of Hephaestus's answers in your own conversation as helpful or not helpful")
    @ApiResponse(responseCode = "200", description = "The answer with its vote")
    @ApiResponse(
            responseCode = "404",
            description = "No answer of Hephaestus to the person has this id",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ConversationEntryDTO setPersonalConversationVote(
            @PathVariable UUID entryId, @Valid @RequestBody ConversationVoteRequestDTO request) {
        throw notYet();
    }

    @RecentSignInExempt(reason = "clears the person's own rating, which they can give again")
    @DeleteMapping("/entries/{entryId}/vote")
    @Operation(summary = "Clear the vote on one of Hephaestus's answers in your own conversation")
    public ConversationEntryDTO clearPersonalConversationVote(@PathVariable UUID entryId) {
        throw notYet();
    }

    @RecentSignInExempt(reason = "removes the person's own conversation entry and changes no access")
    @DeleteMapping("/entries/{entryId}")
    @Operation(
            summary = "Delete a question you wrote in your own conversation",
            description = "Erases its text, and every later entry that Hephaestus derived from it. A question "
                    + "Hephaestus has not answered yet is not answered.")
    @ApiResponse(
            responseCode = "204",
            description = "The message is deleted",
            headers =
                    @Header(
                            name = ConversationEntryController.SCOPE_EPOCH_HEADER,
                            description = "The current conversation tree epoch after the deletion",
                            schema = @Schema(type = "integer", format = "int64")))
    @ApiResponse(
            responseCode = "404",
            description = "No question of the person has this id",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<Void> deletePersonalConversationEntry(@PathVariable UUID entryId) {
        throw notYet();
    }

    private static ResponseStatusException notYet() {
        return new ResponseStatusException(
                HttpStatus.NOT_IMPLEMENTED, "Wire preview: B10 and B11 implement this route");
    }
}
