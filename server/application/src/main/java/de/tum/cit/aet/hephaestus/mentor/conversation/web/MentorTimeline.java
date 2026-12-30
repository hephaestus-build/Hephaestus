package de.tum.cit.aet.hephaestus.mentor.conversation.web;

import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnDTO;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorOperations;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Reads the conversations from the Mentor's session and gives them the shape that the app shows. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class MentorTimeline {
    static final String DEFAULT_PAGE = "50";
    private static final int MAX_PAGE = 100;

    private final MentorOperations operations;
    private final ObjectMapper json;

    private ObjectNode query(String section) {
        return json.createObjectNode().put("op", "timeline").put("section", section);
    }

    JsonNode snapshot(long workspace, String conversation) {
        return operations.inspect(workspace, query("snapshot").put("conversation", conversation));
    }

    /** What changed after a position. Without a position, it is the snapshot alone. */
    JsonNode changes(long workspace, long account, String conversation, @Nullable Long after) {
        var query = query("changes").put("conversation", conversation);
        if (after != null) query.put("after", after);
        return operations.inspect(workspace, account, query);
    }

    JsonNode page(long workspace, String conversation, @Nullable String cursor, int size) {
        return operations.inspect(workspace, paged("page", cursor, size).put("conversation", conversation));
    }

    JsonNode thread(long workspace, UUID entry, @Nullable String cursor, int size) {
        return found(operations.inspect(workspace, paged("thread", cursor, size).put("id", entry.toString())));
    }

    JsonNode find(long workspace, String section, UUID id) {
        return found(operations.inspect(workspace, query(section).put("id", id.toString())));
    }

    private ObjectNode paged(String section, @Nullable String cursor, int size) {
        var query = query(section).put("size", Math.clamp(size, 1, MAX_PAGE));
        if (cursor != null) query.put("before", MentorOperations.position(cursor));
        return query;
    }

    private static JsonNode found(JsonNode value) {
        if (value.isNull()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return value;
    }

    ConversationDTO conversation(JsonNode snapshot) {
        var row = (ObjectNode) snapshot.deepCopy();
        for (var turn : row.required("activeTurns")) shown((ObjectNode) turn);
        return json.treeToValue(row, ConversationDTO.class);
    }

    ConversationTurnDTO turn(JsonNode turn) {
        return json.treeToValue(shown((ObjectNode) turn.deepCopy()), ConversationTurnDTO.class);
    }

    ConversationEntryDTO entry(JsonNode entry) {
        var row = shown((ObjectNode) entry.deepCopy());
        row.remove(List.of("imported", "nativeId", "scopeEpoch"));
        var delivery = row.remove("delivery");
        if (delivery != null) row.set("slackDelivery", delivery);
        return json.treeToValue(row, ConversationEntryDTO.class);
    }

    CursorPageDTO<ConversationEntryDTO> entries(JsonNode page) {
        return new CursorPageDTO<>(
                StreamSupport.stream(page.required("content").spliterator(), false)
                        .map(this::entry)
                        .toList(),
                page.path("nextCursor").asString(null));
    }

    private static ObjectNode shown(ObjectNode row) {
        row.remove("room");
        return row.put(
                "surface",
                ConversationEntry.Surface.ofSession(row.required("surface").asString())
                        .name());
    }
}
