package de.tum.cit.aet.hephaestus.mentor.conversation.web;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAgentProperties;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationReadDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationThreadDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationScopeEpoch;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorOperations;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Hidden;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.JsonNode;

@ConversationRoute
@WorkspaceScopedController
@TeamOnly
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequestMapping("/conversation")
@Tag(name = "Conversation")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
public class MentorMessagesController {
    private final MentorOperations operations;
    private final MentorTimeline timeline;
    private final MentorStreams streams;
    private final ConversationSubjects subjects;
    private final ConversationAgentProperties properties;
    private final Clock clock;

    private static <T> ResponseEntity<T> scoped(JsonNode value, T body) {
        return headers(ResponseEntity.ok(), value).body(body);
    }

    private static ResponseEntity.BodyBuilder headers(ResponseEntity.BodyBuilder response, JsonNode value) {
        return response.header(
                        ConversationScopeEpoch.POSITION_HEADER,
                        value.required("position").asString())
                .header(
                        ConversationScopeEpoch.HEADER,
                        value.required("scopeEpoch").asString());
    }

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @GetMapping
    public ResponseEntity<ConversationDTO> getConversation(
            WorkspaceContext workspace, @RequestParam(defaultValue = "main") String conversation) {
        var snapshot = timeline.snapshot(workspace.id(), conversation);
        return scoped(snapshot, timeline.conversation(snapshot));
    }

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @GetMapping("/entries")
    @ApiResponse(
            responseCode = "200",
            description = "The conversation page",
            headers = {
                @Header(
                        name = ConversationScopeEpoch.HEADER,
                        description = "The scope epoch of this page",
                        schema = @Schema(type = "integer", format = "int64")),
                @Header(
                        name = ConversationScopeEpoch.POSITION_HEADER,
                        description = "The Mentor session position at which the server read this page",
                        schema = @Schema(type = "integer", format = "int64"))
            })
    public ResponseEntity<CursorPageDTO<ConversationEntryDTO>> listConversationEntries(
            WorkspaceContext workspace,
            @RequestParam(defaultValue = "main") String conversation,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = MentorTimeline.DEFAULT_PAGE) int size) {
        var page = timeline.page(workspace.id(), conversation, cursor, size);
        return scoped(page, timeline.entries(workspace.id(), page));
    }

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @GetMapping("/entries/{entryId}/thread")
    @ApiResponse(
            responseCode = "200",
            description = "The conversation page",
            headers = {
                @Header(
                        name = ConversationScopeEpoch.HEADER,
                        description = "The scope epoch of this page",
                        schema = @Schema(type = "integer", format = "int64")),
                @Header(
                        name = ConversationScopeEpoch.POSITION_HEADER,
                        description = "The Mentor session position at which the server read this page",
                        schema = @Schema(type = "integer", format = "int64"))
            })
    public ResponseEntity<ConversationThreadDTO> getConversationThread(
            WorkspaceContext workspace,
            @PathVariable UUID entryId,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = MentorTimeline.DEFAULT_PAGE) int size) {
        var thread = timeline.thread(workspace.id(), entryId, cursor, size);
        return scoped(thread, timeline.threaded(workspace.id(), thread));
    }

    @PostMapping("/turns")
    @RateLimited(RateLimit.CONVERSATION_TURNS)
    @Operation(
            summary = "Ask Hephaestus",
            description = "Stores the question before anything is shown and queues a turn. A question while Hephaestus "
                    + "answers waits as a follow-up. Repeating a requestId with the same text about the same work "
                    + "returns the first submission. The same requestId with other text or other work is refused.")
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
            responseCode = "404",
            description =
                    "The person cannot open the work that the question is about, for any reason. Nothing is stored.",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "Hephaestus declines the developer (conversation-refused), the requestId was "
                    + "used for a message with other text, or the parent cannot have a thread",
            content =
                    @Content(
                            mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
                            schema = @Schema(implementation = ProblemDetail.class)))
    public ResponseEntity<ConversationSubmissionDTO> submitConversationTurn(
            WorkspaceContext workspace,
            @RequestParam(defaultValue = "main") String conversation,
            @Valid @RequestBody ConversationTurnRequestDTO request) {
        if (request.text().length() > properties.maxPromptChars())
            throw new InvalidInputException("Your message is too long.");
        long account = MentorOperations.account();
        var at = clock.instant();
        String id = request.requestId().toString();
        var parent = request.parentEntryId();
        var input = operations.said(
                account,
                parent == null ? conversation : "thread:" + parent,
                operations.input("app"),
                id,
                at,
                request.text());
        var message = input.withObject("message");
        if (parent != null) message.put("replyTo", parent.toString());
        if (request.about() != null) message.set("about", subjects.asked(workspace.id(), request.about()));
        operations.submit(workspace.id(), account, id, at, input);
        var submission = timeline.find(workspace.id(), "submission", request.requestId());
        var turn = submission.required("turn");
        return scoped(
                turn,
                new ConversationSubmissionDTO(
                        timeline.turn(turn), timeline.entry(workspace.id(), submission.required("question"))));
    }

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @PatchMapping("/turns/{turnId}/status")
    @Operation(
            summary = "Stop a turn",
            description =
                    "A queued turn never runs and keeps its question. A running turn keeps what Hephaestus already "
                            + "wrote. Stopping an ended turn changes nothing. A turn asked in Slack can be stopped here.")
    public ResponseEntity<ConversationTurnDTO> updateConversationTurnStatus(
            WorkspaceContext workspace,
            @PathVariable UUID turnId,
            @Valid @RequestBody ConversationTurnStatusRequestDTO request) {
        if (request.status() != ConversationTurn.Status.STOPPED)
            throw new InvalidInputException("You can only stop a turn.");
        var row = timeline.find(workspace.id(), "turn", turnId);
        var current = timeline.turn(row);
        if (current.status().isTerminal()) return scoped(row, current);
        operations.change(
                workspace.id(),
                operations
                        .input("stop")
                        .put("conversation", row.required("room").asString())
                        .put("turn", turnId.toString()));
        var updated = timeline.find(workspace.id(), "turn", turnId);
        return scoped(updated, timeline.turn(updated));
    }

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @PutMapping("/read")
    public ResponseEntity<ConversationReadDTO> markConversationRead(
            WorkspaceContext workspace,
            @RequestParam(defaultValue = "main") String conversation,
            @Valid @RequestBody ConversationReadRequestDTO read) {
        mark(workspace.id(), conversation, "at:" + read.at(), "read");
        var snapshot = timeline.snapshot(workspace.id(), conversation);
        var shown = timeline.conversation(snapshot);
        return scoped(snapshot, new ConversationReadDTO(shown.lastReadAt(), shown.position()));
    }

    private void mark(long workspace, String conversation, String message, String op) {
        operations.change(
                workspace,
                operations
                        .input("mark")
                        .put("conversation", conversation)
                        .put("message", message)
                        .put("op", op));
    }

    private void markEntry(long workspace, UUID entryId, String op) {
        var row = timeline.find(workspace, "entry", entryId);
        mark(
                workspace,
                row.required("room").asString(),
                row.required("nativeId").asString(),
                op);
    }

    private ResponseEntity<ConversationEntryDTO> vote(long workspace, UUID entryId, String op) {
        markEntry(workspace, entryId, op);
        var row = timeline.find(workspace, "entry", entryId);
        return scoped(row, timeline.entry(workspace, row));
    }

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @PutMapping("/entries/{entryId}/vote")
    public ResponseEntity<ConversationEntryDTO> setConversationVote(
            WorkspaceContext workspace,
            @PathVariable UUID entryId,
            @Valid @RequestBody ConversationVoteRequestDTO request) {
        return vote(workspace.id(), entryId, request.vote() == ConversationEntry.Vote.HELPFUL ? "up" : "down");
    }

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @DeleteMapping("/entries/{entryId}/vote")
    @RecentSignInExempt(reason = "Clears a personal rating")
    public ResponseEntity<ConversationEntryDTO> clearConversationVote(
            WorkspaceContext workspace, @PathVariable UUID entryId) {
        return vote(workspace.id(), entryId, "clearVote");
    }

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @DeleteMapping("/entries/{entryId}")
    @RecentSignInExempt(reason = "Removes a personal message")
    public ResponseEntity<Void> deleteConversationEntry(WorkspaceContext workspace, @PathVariable UUID entryId) {
        markEntry(workspace.id(), entryId, "erase");
        return removed(workspace.id());
    }

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @DeleteMapping
    @RecentSignInExempt(reason = "Removes a personal conversation")
    public ResponseEntity<Void> deleteConversation(
            WorkspaceContext workspace, @RequestParam(defaultValue = "main") String conversation) {
        operations.change(
                workspace.id(),
                operations.input("conversation").put("id", conversation).put("op", "erase"));
        return removed(workspace.id());
    }

    private ResponseEntity<Void> removed(long workspace) {
        var response = ResponseEntity.status(HttpStatus.NO_CONTENT);
        return headers(response, timeline.snapshot(workspace, "main")).build();
    }

    @Hidden
    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @RateLimitExempt(reason = "Reads committed messages without requesting a model")
    public SseEmitter streamConversationEvents(
            WorkspaceContext workspace,
            HttpServletResponse response,
            @RequestParam(defaultValue = "main") String conversation) {
        long account = MentorOperations.account();
        var first = timeline.snapshot(workspace.id(), conversation);
        response.setHeader(
                ConversationScopeEpoch.HEADER, first.required("scopeEpoch").asString());
        response.setHeader(
                ConversationScopeEpoch.POSITION_HEADER,
                first.required("position").asString());
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        return streams.open(workspace.id(), account, conversation, first, new ConversationEventEmitter(response));
    }
}
