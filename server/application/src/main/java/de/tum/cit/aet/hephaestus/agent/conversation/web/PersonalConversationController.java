package de.tum.cit.aet.hephaestus.agent.conversation.web;

import de.tum.cit.aet.hephaestus.conversation.ConversationDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurnDTO;
import de.tum.cit.aet.hephaestus.core.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.exception.InvalidInputException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.web.CursorPageDTO;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** The person's conversation with Hephaestus outside a workspace. */
@RestController
@ConditionalOnServerRole
@RequestMapping("/user/conversation")
@Tag(name = "Conversation", description = "The developer's conversation with Hephaestus")
@PreAuthorize("isAuthenticated()")
@WorkspaceAgnostic("The person's own conversation belongs to the authenticated account")
@RequiredArgsConstructor
public class PersonalConversationController {

    private final ConversationRequestScope scope;
    private final PersonalConversationAccess access;
    private final ConversationLiveHub hub;
    private final ConversationCapabilities capabilities;

    @PostMapping("/turns")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(
            summary = "Ask Hephaestus in your own conversation",
            description = "Stores the question before anything is shown and opens one request. Repeating a requestId "
                    + "returns the first submission. Anchors and threads are not accepted here in 1.0.")
    @ApiResponse(responseCode = "202", description = "The stored question and its request")
    @ApiResponse(
            responseCode = "404",
            description = "Asking in your own conversation is off on this server, or Hephaestus cannot answer the "
                    + "person here",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Hephaestus declines the person (conversation-refused), or the question is rejected "
                    + "(conversation-rejected): an anchor, a reused requestId, a thread parent, or erased data",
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
        if (!capabilities.canAsk(null)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return scope.write(account -> access.submit(account, request));
    }

    @RecentSignInExempt(reason = "removes the person's own conversation and changes no access")
    @DeleteMapping
    @Operation(
            summary = "Delete your own conversation",
            description = "Erases every question in it and everything Hephaestus derived from them. A question "
                    + "Hephaestus has not answered yet is not answered. Deleting a conversation that has nothing in it "
                    + "changes nothing.")
    @ApiResponse(responseCode = "204", description = "The conversation is deleted")
    @ApiResponse(
            responseCode = "503",
            description = "Hephaestus is busy with this conversation (conversation-busy)",
            headers =
                    @Header(
                            name = HttpHeaders.RETRY_AFTER,
                            description = "Seconds to wait before trying again",
                            required = true,
                            schema = @Schema(type = "integer")))
    public ResponseEntity<Void> deletePersonalConversation() {
        return scope.write(account -> {
            access.deleteConversation(account);
            return ResponseEntity.noContent().build();
        });
    }

    @GetMapping
    @Operation(
            summary = "Your own conversation: what runs now, its threads and how far it reached",
            description = "An account that never asked gets the empty conversation, with no id. This conversation has "
                    + "no read marker in 1.0, so lastReadAt is absent.")
    @ApiResponse(
            responseCode = "200",
            description = "The personal conversation",
            headers =
                    @Header(
                            name = ConversationController.SCOPE_EPOCH_HEADER,
                            description = ConversationController.SCOPE_EPOCH_READ,
                            schema = @Schema(type = "integer", format = "int64")))
    @ApiResponse(
            responseCode = "503",
            description = "Hephaestus is busy with this conversation (conversation-busy)",
            headers =
                    @Header(
                            name = HttpHeaders.RETRY_AFTER,
                            description = "Seconds to wait before trying again",
                            required = true,
                            schema = @Schema(type = "integer")))
    public ResponseEntity<ConversationDTO> getPersonalConversation() {
        // The authority check holds a shared lock on the account through the read.
        return scope.write(account -> {
            ConversationDTO conversation = access.conversation(account);
            return ConversationController.inScope(conversation.scopeEpoch(), conversation);
        });
    }

    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Hidden
    public SseEmitter streamPersonalConversationEvents(HttpServletResponse response) {
        ConversationLiveController.prepareStream(response);
        return scope.write(account -> {
            var stamp = access.admitRead(account);
            return hub.subscribe(new ConversationLiveHub.Mount.Personal(stamp), new ConversationEventEmitter(response));
        });
    }

    @GetMapping("/entries")
    @Operation(summary = "A page of top-level messages, oldest first; pass nextCursor as cursor for older ones")
    @ApiResponse(
            responseCode = "200",
            description = "One page of messages",
            headers =
                    @Header(
                            name = ConversationController.SCOPE_EPOCH_HEADER,
                            description = ConversationController.SCOPE_EPOCH_READ,
                            schema = @Schema(type = "integer", format = "int64")))
    @ApiResponse(
            responseCode = "503",
            description = "Hephaestus is busy with this conversation (conversation-busy)",
            headers =
                    @Header(
                            name = HttpHeaders.RETRY_AFTER,
                            description = "Seconds to wait before trying again",
                            required = true,
                            schema = @Schema(type = "integer")))
    public ResponseEntity<CursorPageDTO<ConversationEntryDTO>> listPersonalConversationEntries(
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "" + ConversationTimeline.DEFAULT_PAGE) int size) {
        return scope.write(account -> {
            long scopeEpoch = access.scopeEpoch(account);
            return ConversationController.inScope(scopeEpoch, access.entries(account, cursor, size));
        });
    }

    @GetMapping("/turns/{turnId}")
    @Operation(summary = "One request of your own conversation, with its status")
    @ApiResponse(
            responseCode = "200",
            description = "The request and its status",
            headers =
                    @Header(
                            name = ConversationController.SCOPE_EPOCH_HEADER,
                            description = ConversationController.SCOPE_EPOCH_READ,
                            schema = @Schema(type = "integer", format = "int64")))
    @ApiResponse(
            responseCode = "404",
            description = "No request of the person has this id",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "Hephaestus is busy with this conversation (conversation-busy)",
            headers =
                    @Header(
                            name = HttpHeaders.RETRY_AFTER,
                            description = "Seconds to wait before trying again",
                            required = true,
                            schema = @Schema(type = "integer")))
    public ResponseEntity<ConversationTurnDTO> getPersonalConversationTurn(@PathVariable UUID turnId) {
        return scope.write(account -> {
            ConversationTurnDTO turn = access.turn(account, turnId);
            return ConversationController.inScope(turn.scopeEpoch(), turn);
        });
    }

    @PatchMapping("/turns/{turnId}/status")
    @Operation(
            summary = "Stop a request of your own conversation",
            description = "A queued request never runs and keeps its question. A running one keeps what Hephaestus "
                    + "already wrote. Stopping an ended request changes nothing.")
    @ApiResponse(responseCode = "200", description = "The request and its status")
    @ApiResponse(responseCode = "400", description = "The requested status is invalid")
    @ApiResponse(
            responseCode = "404",
            description = "No request of the person has this id",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "503",
            description = "Hephaestus is busy with this conversation (conversation-busy)",
            headers =
                    @Header(
                            name = HttpHeaders.RETRY_AFTER,
                            description = "Seconds to wait before trying again",
                            required = true,
                            schema = @Schema(type = "integer")))
    public ConversationTurnDTO updatePersonalConversationTurnStatus(
            @PathVariable UUID turnId, @Valid @RequestBody ConversationTurnStatusRequestDTO request) {
        if (request.status() != ConversationTurn.Status.STOPPED) {
            throw new InvalidInputException("A turn can only be stopped.");
        }
        return scope.write(account -> access.stop(account, turnId));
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
                            name = ConversationController.SCOPE_EPOCH_HEADER,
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
        return scope.write(account -> {
            access.deleteEntry(account, entryId);
            return ResponseEntity.noContent()
                    .header(ConversationController.SCOPE_EPOCH_HEADER, Long.toString(access.scopeEpoch(account)))
                    .build();
        });
    }
}
