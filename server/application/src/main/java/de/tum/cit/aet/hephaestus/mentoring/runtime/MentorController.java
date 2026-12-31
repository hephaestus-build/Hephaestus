package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimitExempt;
import de.tum.cit.aet.hephaestus.accounts.access.RecentSignInExempt;
import de.tum.cit.aet.hephaestus.mentoring.runtime.MentorOperations.MentorPositionDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.Storable;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.media.Schema;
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
public class MentorController {
    private static final int PAGE = 50;

    private final MentorOperations operations;
    private final ObjectMapper json;

    public record MentorConversationDTO(
            @NonNull String id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean archived) {}

    public record MentorConversationChangeDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean archived) {}

    @Schema(description = "One thing that happened with your Mentor, or that it did")
    public record MentorActivityDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long position,

            @NonNull String at,

            @Schema(description = "What started it, such as you, an event or a message") @NonNull
            String source,

            @NonNull String kind,

            @Schema(description = "What the Mentor did, or what you changed") @Nullable
            String action,

            @Nullable String conversation,
            @Nullable String reason) {}

    public record MentorNoteDTO(
            @NonNull String id,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long revision,

            @NonNull String text,

            @Schema(description = "Whether you wrote the note", requiredMode = Schema.RequiredMode.REQUIRED)
            boolean own) {}

    public record MentorNoteChangeDTO(
            @Schema(description = "The revision that you change. Absent for a new note") @Nullable
            Long expectedRevision,

            @NonNull @NotBlank @Storable String text) {}

    public record MentorMatchDTO(
            @NonNull String conversation,
            @NonNull String at,
            @NonNull UUID entryId,
            @Nullable UUID parentEntryId,
            @Nullable String roomId) {}

    private ObjectNode query(String op) {
        return json.createObjectNode().put("op", op);
    }

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @GetMapping("/conversations")
    public List<MentorConversationDTO> listConversations(WorkspaceContext workspace) {
        var rows = operations.inspect(workspace.id(), query("conversations").put("after", 0));
        return rows.valueStream()
                // A thread belongs to a message of another conversation, which lists it.
                .filter(row -> !row.required("id").asString().startsWith("thread:"))
                .map(row -> new MentorConversationDTO(
                        row.required("id").asString(),
                        "closed".equals(row.required("state").asString())))
                .toList();
    }

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @PostMapping("/conversations")
    public MentorConversationDTO openConversation(WorkspaceContext workspace, @RequestParam UUID requestId) {
        change(workspace, requestId.toString(), "open");
        return new MentorConversationDTO(requestId.toString(), false);
    }

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @PatchMapping("/conversations/{id}")
    public MentorConversationDTO archiveOrReopen(
            WorkspaceContext workspace,
            @PathVariable String id,
            @Valid @RequestBody MentorConversationChangeDTO change) {
        change(workspace, id, change.archived() ? "archive" : "reopen");
        return new MentorConversationDTO(id, change.archived());
    }

    private void change(WorkspaceContext workspace, String conversation, String op) {
        operations.change(
                workspace.id(),
                operations.input("conversation").put("id", conversation).put("op", op));
    }

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @GetMapping("/conversations/search")
    public CursorPageDTO<MentorMatchDTO> searchMessages(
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
                        .map(row -> new MentorMatchDTO(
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

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @GetMapping("/mentor/activity")
    public CursorPageDTO<MentorActivityDTO> getMentorActivity(
            WorkspaceContext workspace, @RequestParam @Nullable String cursor) {
        var rows = operations.inspect(
                workspace.id(), query("journal").put("after", cursor == null ? 0 : MentorOperations.position(cursor)));
        var entries =
                rows.valueStream().limit(PAGE).map(MentorController::activity).toList();
        return new CursorPageDTO<>(
                entries, rows.size() > PAGE ? Long.toString(entries.getLast().position()) : null);
    }

    private static MentorActivityDTO activity(JsonNode row) {
        var body = row.required("body");
        boolean act = "act".equals(body.required("kind").asString());
        String kind = body.required(act ? "act" : "kind").asString();
        return new MentorActivityDTO(
                row.required("n").longValue(),
                row.required("at").asString(),
                row.required("cause").required("source").asString(),
                kind,
                body.path("op").asString(null),
                body.path("conversation").asString(null),
                body.path("reason").asString(null));
    }

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @GetMapping("/mentor/notes")
    public List<MentorNoteDTO> listNotes(WorkspaceContext workspace) {
        return operations
                .inspect(workspace.id(), query("notes").put("after", 0))
                .valueStream()
                .map(row -> new MentorNoteDTO(
                        row.required("id").asString(),
                        row.required("revision").longValue(),
                        row.required("text").asString(),
                        !"session".equals(row.required("by").asString())))
                .toList();
    }

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @PutMapping("/mentor/notes/{id}")
    public MentorPositionDTO saveNote(
            WorkspaceContext workspace, @PathVariable String id, @Valid @RequestBody MentorNoteChangeDTO note) {
        return operations.change(
                workspace.id(),
                operations
                        .input("note")
                        .put("id", id)
                        .put("expectedRevision", note.expectedRevision())
                        .put("text", note.text()));
    }

    @RateLimitExempt(reason = MentorOperations.STARTS_NO_MODEL)
    @DeleteMapping("/mentor/notes/{id}")
    @RecentSignInExempt(reason = "Removes a personal note without changing access")
    public MentorPositionDTO removeNote(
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
