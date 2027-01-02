package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.accounts.account.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.account.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionOperations.ConversationPositionDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedController;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.Storable;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@WorkspaceScopedController
@TeamOnly
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@Tag(name = "Conversation")
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequiredArgsConstructor
public class ConversationController {
    private static final int PAGE = 50;

    private final PersonalSessionOperations operations;
    private final ObjectMapper json;

    public record ConversationSummaryDTO(
            @NonNull String id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean archived) {}

    public record ConversationChangeDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean archived) {}

    @Schema(description = "An action by Hephaestus or a change that you made")
    public record HephaestusActivityDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long position,

            @NonNull String at,

            @Schema(description = "What started it, such as you, an event or a message") @NonNull
            String source,

            @NonNull String kind,

            @Schema(description = "What Hephaestus did, or what you changed") @Nullable
            String action,

            @Nullable String conversation,
            @Nullable String reason) {}

    public record PersonalNoteDTO(
            @NonNull String id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long revision,

            @NonNull String text,

            @Schema(description = "Whether you wrote the note", requiredMode = Schema.RequiredMode.REQUIRED)
            boolean own) {}

    public record PersonalNoteChangeDTO(
            @Schema(description = "The revision that you change. Absent for a new note") @Nullable
            Long expectedRevision,

            @NonNull @NotBlank @Storable String text) {}

    public record MessageMatchDTO(
            @NonNull String conversation,
            @NonNull String at,
            @NonNull UUID entryId,
            @Nullable UUID parentEntryId,
            @Nullable String roomId) {}

    private ObjectNode query(String op) {
        return json.createObjectNode().put("op", op);
    }

    @RateLimitExempt(reason = PersonalSessionOperations.STARTS_NO_MODEL)
    @GetMapping("/mentoring/conversations")
    public List<ConversationSummaryDTO> listConversations(WorkspaceContext workspace) {
        var rows = operations.inspect(workspace.id(), query("conversations").put("after", 0));
        return rows.valueStream()
                // A thread belongs to a message of another conversation, which lists it.
                .filter(row -> !row.required("id").asString().startsWith("thread:"))
                .map(row -> new ConversationSummaryDTO(
                        row.required("id").asString(),
                        "closed".equals(row.required("state").asString())))
                .toList();
    }

    @RateLimitExempt(reason = PersonalSessionOperations.STARTS_NO_MODEL)
    @PostMapping("/mentoring/conversations")
    public ConversationSummaryDTO openConversation(WorkspaceContext workspace, @RequestParam UUID requestId) {
        change(workspace, requestId.toString(), "open");
        return new ConversationSummaryDTO(requestId.toString(), false);
    }

    @RateLimitExempt(reason = PersonalSessionOperations.STARTS_NO_MODEL)
    @PatchMapping("/mentoring/conversations/{conversationId}")
    public ConversationSummaryDTO archiveOrReopen(
            WorkspaceContext workspace,
            @PathVariable String conversationId,
            @Valid @RequestBody ConversationChangeDTO change) {
        change(workspace, conversationId, change.archived() ? "archive" : "reopen");
        return new ConversationSummaryDTO(conversationId, change.archived());
    }

    private void change(WorkspaceContext workspace, String conversation, String op) {
        operations.change(
                workspace.id(),
                operations.input("conversation").put("id", conversation).put("op", op));
    }

    @RateLimitExempt(reason = PersonalSessionOperations.STARTS_NO_MODEL)
    @GetMapping("/mentoring/messages")
    public CursorPageDTO<MessageMatchDTO> searchMessages(
            WorkspaceContext workspace,
            @RequestParam String query,
            @RequestParam @Nullable String conversation,
            @RequestParam @Nullable String cursor) {
        var search = query("search").put("query", query);
        if (conversation != null) search.putArray("conversations").add(conversation);
        if (cursor != null) search.put("cursor", cursor);
        var page = operations.inspect(workspace.id(), search);
        if (!page.required("omitted").isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return new CursorPageDTO<>(
                page.required("matches")
                        .valueStream()
                        .map(row -> new MessageMatchDTO(
                                row.required("conversation").asString(),
                                row.required("at").asString(),
                                UUID.fromString(row.required("entryId").asString()),
                                row.has("parentEntryId")
                                        ? UUID.fromString(
                                                row.required("parentEntryId").asString())
                                        : null,
                                row.path("roomId").asString(null)))
                        .toList(),
                page.path("cursor").asString(null));
    }

    @RateLimitExempt(reason = PersonalSessionOperations.STARTS_NO_MODEL)
    @GetMapping("/activity")
    public CursorPageDTO<HephaestusActivityDTO> getHephaestusActivity(
            WorkspaceContext workspace, @RequestParam @Nullable String cursor) {
        var rows = operations.inspect(
                workspace.id(),
                query("activity").put("after", cursor == null ? 0 : PersonalSessionOperations.position(cursor)));
        var entries = rows.valueStream()
                .limit(PAGE)
                .map(ConversationController::activity)
                .toList();
        return new CursorPageDTO<>(
                entries, rows.size() > PAGE ? Long.toString(entries.getLast().position()) : null);
    }

    private static HephaestusActivityDTO activity(JsonNode row) {
        return new HephaestusActivityDTO(
                row.required("position").longValue(),
                row.required("at").asString(),
                row.required("source").asString(),
                row.required("kind").asString(),
                null,
                row.required("conversation").asString(),
                row.path("reason").asString(null));
    }

    @RateLimitExempt(reason = PersonalSessionOperations.STARTS_NO_MODEL)
    @GetMapping("/notes")
    public List<PersonalNoteDTO> listNotes(WorkspaceContext workspace) {
        return operations
                .inspect(workspace.id(), query("notes").put("after", 0))
                .valueStream()
                .map(row -> new PersonalNoteDTO(
                        row.required("id").asString(),
                        row.required("revision").longValue(),
                        row.required("text").asString(),
                        !"session".equals(row.required("by").asString())))
                .toList();
    }

    @RateLimitExempt(reason = PersonalSessionOperations.STARTS_NO_MODEL)
    @PutMapping("/notes/{id}")
    @ApiResponse(responseCode = "200", description = "Saved", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "The note changed since it was read. Nothing is stored")
    public ConversationPositionDTO saveNote(
            WorkspaceContext workspace, @PathVariable String id, @Valid @RequestBody PersonalNoteChangeDTO note) {
        return operations.change(
                workspace.id(),
                operations
                        .input("note")
                        .put("id", id)
                        .put("expectedRevision", note.expectedRevision())
                        .put("text", note.text()));
    }

    @RateLimitExempt(reason = PersonalSessionOperations.STARTS_NO_MODEL)
    @DeleteMapping("/notes/{id}")
    @RecentSignInExempt(reason = "Removes a personal note without changing access")
    @ApiResponse(responseCode = "200", description = "Removed", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "409", description = "The note changed since it was read. Nothing is removed")
    public ConversationPositionDTO removeNote(
            WorkspaceContext workspace, @PathVariable String id, @RequestParam long expectedRevision) {
        return operations.change(
                workspace.id(),
                operations
                        .input("note")
                        .put("id", id)
                        .put("expectedRevision", expectedRevision)
                        .putNull("text"));
    }
}
