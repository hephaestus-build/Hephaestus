package de.tum.cit.aet.hephaestus.connections.provider.outline.client;

import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineComments;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Calls the comments of Outline with the key of the grant, and tells the connection whether Outline accepted the key. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
class GrantedOutlineComments implements OutlineComments {
    private final OutlineKeys keys;
    private final OutlineApiClient client;

    @Override
    public Optional<Comment> find(Access access, UUID comment) {
        return call(access, key -> client.comment(access.serverUrl(), key, comment))
                .map(row -> new Comment(
                        required(row.getId()),
                        required(row.getDocumentId()),
                        row.getParentCommentId(),
                        required(row.getCreatedById()),
                        GrantedOutlineContent.textOf(row.getData()),
                        reactions(row.getReactions())));
    }

    @Override
    public void reply(Access access, UUID id, UUID document, UUID parent, List<String> paragraphs, Runnable admit) {
        write(
                access,
                "/api/comments.create",
                Map.of(
                        "id", id.toString(),
                        "documentId", document.toString(),
                        "parentCommentId", parent.toString(),
                        "data", document(paragraphs)),
                admit);
    }

    @Override
    public void edit(Access access, UUID comment, List<String> paragraphs, Runnable admit) {
        write(
                access,
                "/api/comments.update",
                Map.of("id", comment.toString(), "data", document(paragraphs)),
                admit);
    }

    @Override
    public void delete(Access access, UUID comment, Runnable admit) {
        write(access, "/api/comments.delete", Map.of("id", comment.toString()), admit);
    }

    @Override
    public void react(Access access, UUID comment, String emoji, Runnable admit) {
        write(access, "/api/comments.add_reaction", Map.of("id", comment.toString(), "emoji", emoji), admit);
    }

    @Override
    public void unreact(Access access, UUID comment, String emoji, Runnable admit) {
        write(access, "/api/comments.remove_reaction", Map.of("id", comment.toString(), "emoji", emoji), admit);
    }

    private void write(Access access, String path, Map<String, Object> body, Runnable admit) {
        call(access, key -> {
            admit.run();
            client.write(access.serverUrl(), key, path, body);
            return true;
        });
    }

    private <T> T call(Access access, Function<String, T> request) {
        return OutlineKeys.Attempt.call(keys, access, () -> {
            var key = keys.keyOf(access)
                    .orElseThrow(() ->
                            new EntityNotFoundException("Outline connection", Long.toString(access.workspaceId())));
            return request.apply(key.token());
        });
    }

    /** Text nodes only, so that nothing in the text becomes a link, an image or a mention. */
    private static Map<String, Object> document(List<String> paragraphs) {
        return Map.of(
                "type",
                "doc",
                "content",
                paragraphs.stream()
                        .map(text -> Map.of(
                                "type", "paragraph", "content", List.of(Map.of("type", "text", "text", text))))
                        .toList());
    }

    private static Map<String, Set<String>> reactions(@Nullable List<Object> rows) {
        var result = new HashMap<String, Set<String>>();
        if (rows == null) return result;
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> reaction)
                    || !(reaction.get("emoji") instanceof String emoji)
                    || !(reaction.get("userIds") instanceof List<?> users)) throw incomplete();
            var ids = result.computeIfAbsent(emoji, _ -> new HashSet<>());
            for (Object user : users) if (user instanceof String id) ids.add(id);
        }
        return result;
    }

    private static String required(@Nullable String value) {
        if (value == null || value.isBlank()) throw incomplete();
        return value;
    }

    private static OutlineApiException incomplete() {
        return new OutlineApiException("Outline returned an incomplete comment");
    }
}
