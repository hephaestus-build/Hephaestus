package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client;

import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineComment;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineDocumentModel;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineRevision;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.client.model.OutlineUser;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Access;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineRequests;
import de.tum.cit.aet.hephaestus.platform.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import tools.jackson.databind.json.JsonMapper;

/** Reads with the key of the grant, and tells the connection whether Outline accepted that key. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
class GrantedOutlineContent implements OutlineContent {
    private static final Logger log = LoggerFactory.getLogger(GrantedOutlineContent.class);
    private final OutlineKeys keys;
    private final OutlineApiClient client;

    @Override
    public Catalog catalog(Access access, CatalogMode mode) {
        try {
            return read(access, key -> {
                String url = access.serverUrl();
                var rows = mode instanceof Person person
                        ? client.listCollections(url, key, person)
                        : client.listCollections(url, key, waits(mode));
                String origin = OutlineOriginPolicy.originOf(url);
                return new Entries(rows.stream()
                        .map(row -> new Entry(
                                row.getId(),
                                origin,
                                row.getName(),
                                row.getUrlId(),
                                row.getColor(),
                                row.getIcon(),
                                row.getDescription(),
                                switch (row.getPermission()) {
                                    case READ, READ_WRITE -> row.getPermission().getValue();
                                    case null, default -> null;
                                },
                                row.getArchivedAt(),
                                row.getDeletedAt()))
                        .toList());
            });
        } catch (OutlineApiException failure) {
            return failed(failure);
        }
    }

    @Override
    public Compared compare(Access access, String document, UUID from, UUID to) {
        try {
            return read(access, key -> OutlineActivity.compare(client, access, key, document, from, to))
                    .<Compared>map(pair -> pair)
                    .orElse(Absent.INSTANCE);
        } catch (EntityNotFoundException ended) {
            return Absent.INSTANCE;
        } catch (OutlineApiException failure) {
            var failed = failed(failure);
            return failed.temporary() ? failed : Absent.INSTANCE;
        }
    }

    @Override
    public Optional<List<Comment>> comments(Access access, String documentId, Mode mode) {
        try {
            return read(
                    access,
                    key -> Optional.of(comments(
                            documentId,
                            OutlineActivity.comments(client, access.serverUrl(), key, documentId, waits(mode)))));
        } catch (OutlineApiException failure) {
            log.warn("Outline did not confirm comments for connectionId={}", access.connectionId());
            return Optional.empty();
        }
    }

    @Override
    public Optional<List<Revision>> revisions(Access access, String documentId, Mode mode) {
        try {
            return read(
                    access,
                    key -> Optional.of(revisions(
                            documentId,
                            OutlineActivity.revisions(client, access.serverUrl(), key, documentId, waits(mode)))));
        } catch (OutlineApiException failure) {
            log.warn("Outline did not confirm revisions for connectionId={}", access.connectionId());
            return Optional.empty();
        }
    }

    @Override
    public List<DocumentUser> listDocumentUsers(Access access, String documentId, @Nullable String userId, Mode mode) {
        return read(
                access,
                key -> OutlineMemberships.documentUsers(
                        client, access.serverUrl(), key, documentId, userId, waits(mode)));
    }

    @Override
    public CollectionAccess listDocumentMemberships(Access access, String documentId, Mode mode) {
        return read(
                access,
                key -> OutlineMemberships.memberships(
                        client, access.serverUrl(), key, "documents", documentId, waits(mode)));
    }

    @Override
    public Optional<CollectionAccess> collectionAccess(Access access, String collectionId, Mode mode) {
        try {
            return read(
                    access,
                    key -> Optional.ofNullable(OutlineMemberships.collectionAccess(
                            client, access.serverUrl(), key, collectionId, waits(mode))));
        } catch (OutlineApiException failure) {
            log.warn("Outline did not list who can open a collection for connectionId={}", access.connectionId());
            return Optional.empty();
        }
    }

    @Override
    public Optional<List<String>> groupMembers(Access access, String groupId, Mode mode) {
        try {
            return read(
                    access,
                    key -> Optional.of(
                            OutlineMemberships.groupMembers(client, access.serverUrl(), key, groupId, waits(mode))));
        } catch (OutlineApiException failure) {
            log.warn("Outline did not list the members of a group for connectionId={}", access.connectionId());
            return Optional.empty();
        }
    }

    @Override
    public Deletion collectionDeleted(Access access, String id, Mode mode) {
        try {
            return waits(mode).read(() -> read(access, key -> client.collectionDeleted(access.serverUrl(), key, id)));
        } catch (OutlineApiException failure) {
            log.warn(
                    "outline.sync: could not confirm deletion for workspaceId={}, collectionId={}: {}",
                    access.workspaceId(),
                    id,
                    failure.getClass().getSimpleName());
            return Deletion.UNKNOWN;
        }
    }

    @Override
    public Content text(Access access, Part part, String id, Mode mode) {
        var waits = waits(mode);
        String url = access.serverUrl();
        try {
            return switch (part) {
                case DOCUMENTS -> read(access, key -> listing(client.listDocuments(url, key, id, waits)));
                case ARCHIVE -> read(access, key -> listing(client.listArchivedDocuments(url, key, id, waits)));
                case TREE -> waits.read(() -> read(access, key -> json(client.listCollectionDocuments(url, key, id))));
                case DOCUMENT, READABLE_DOCUMENT ->
                    waits.read(() -> read(
                            access,
                            key -> (part == Part.DOCUMENT
                                            ? client.getDocumentInfo(url, key, id)
                                            : client.findReadableDocument(url, key, id))
                                    .<Content>map(GrantedOutlineContent::document)
                                    .orElse(Absent.INSTANCE)));
                case MARKDOWN ->
                    waits.read(() -> read(
                            access,
                            key -> Optional.ofNullable(client.exportDocument(url, key, id))
                                    .map(Text::new)
                                    .orElseThrow(() -> new OutlineApiException("Outline returned no document text"))));
            };
        } catch (OutlineApiException failure) {
            return failed(failure);
        }
    }

    private static LimitWaits waits(CatalogMode mode) {
        return mode == Mode.JOB ? LimitWaits.JOB : LimitWaits.DELIVERY;
    }

    private <T> T read(Access access, Function<String, T> request) {
        return OutlineKeys.Attempt.call(keys, access, () -> {
            var key = keys.keyOf(access)
                    .orElseThrow(() ->
                            new EntityNotFoundException("Outline connection", Long.toString(access.workspaceId())));
            return request.apply(key.token());
        });
    }

    private static Failed failed(OutlineApiException failure) {
        return new Failed(
                failure.getCause() instanceof WebClientResponseException
                        ? "Outline answered with an error"
                        : Objects.requireNonNullElse(failure.getMessage(), "Outline API call failed"),
                TransientFailures.isTransient(failure));
    }

    static Listing listing(List<OutlineDocumentModel> rows) {
        return new Listing(rows.stream().map(GrantedOutlineContent::document).toList());
    }

    static Document document(OutlineDocumentModel row) {
        return new Document(
                row.getId(),
                row.getCollectionId(),
                row.getParentDocumentId(),
                row.getTitle(),
                row.getUrl(),
                row.getUrlId(),
                row.getCreatedAt(),
                row.getUpdatedAt(),
                row.getPublishedAt(),
                row.getArchivedAt(),
                row.getDeletedAt(),
                author(row.getCreatedBy()),
                author(row.getUpdatedBy()),
                row.getCollaboratorIds(),
                row.getRevision(),
                row.getText());
    }

    private static @Nullable Author author(@Nullable OutlineUser user) {
        return user == null ? null : new Author(user.getId(), user.getName());
    }

    private static Text json(Object value) {
        return new Text(JsonMapper.shared().writeValueAsString(value));
    }

    /** Only the document requested by the grant can own a page. An invalid page proves no absence. */
    static List<Revision> revisions(String document, List<OutlineRevision> rows) {
        var result = new ArrayList<Revision>();
        for (var row : rows) {
            if (!document.equals(row.getDocumentId())) throw invalid();
            if (row.getDeletedAt() != null) continue;
            if (row.getCreatedAt() == null) throw invalid();
            result.add(new Revision(id(row.getId()), row.getCreatedAt(), id(row.getCreatedById())));
        }
        return List.copyOf(result);
    }

    static OutlineRequests.Comment comment(OutlineComment row, String owner) {
        return new OutlineRequests.Comment(
                id(row.getId()),
                id(row.getDocumentId()),
                row.getParentCommentId(),
                id(row.getCreatedById()),
                textOf(row.getData()),
                row.getAnchorText(),
                row.getResolvedAt() != null,
                mentions(row.getData(), owner),
                reactions(row.getReactions()));
    }

    /** A label or pasted mention URL cannot address a question to this account. */
    private static boolean mentions(@Nullable Object value, String account) {
        if (!(value instanceof Map<?, ?> node)) return false;
        if ("mention".equals(node.get("type")))
            return node.get("attrs") instanceof Map<?, ?> attrs
                    && "user".equals(attrs.get("type"))
                    && account.equals(attrs.get("modelId"));
        return node.get("content") instanceof List<?> children
                && children.stream().anyMatch(child -> mentions(child, account));
    }

    private static Map<String, Set<String>> reactions(@Nullable List<Object> rows) {
        var result = new HashMap<String, Set<String>>();
        if (rows == null) return result;
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> reaction)
                    || !(reaction.get("emoji") instanceof String emoji)
                    || !(reaction.get("userIds") instanceof List<?> users)) throw invalid();
            var ids = result.computeIfAbsent(emoji, _ -> new HashSet<>());
            for (Object user : users) if (user instanceof String id) ids.add(id);
        }
        return result;
    }

    static List<Comment> comments(String document, List<OutlineComment> rows) {
        var result = new ArrayList<Comment>();
        var roots = new HashSet<String>();
        int remaining = 1_048_576;
        for (var row : rows) {
            if (!document.equals(row.getDocumentId())
                    || row.getCreatedAt() == null
                    || row.getUpdatedAt() == null
                    || row.getUpdatedAt().isBefore(row.getCreatedAt())) throw invalid();
            String text = textOf(row.getData());
            var parent = row.getParentCommentId();
            if (parent == null) roots.add(id(row.getId()));
            String anchor = row.getAnchorText();
            if (anchor != null && (anchor.isBlank() || anchor.length() > 4096)) anchor = null;
            remaining -= text.length() + (anchor == null ? 0 : anchor.length());
            if (remaining < 0 || text.indexOf(0) >= 0 || (anchor != null && anchor.indexOf(0) >= 0)) throw invalid();
            result.add(new Comment(
                    id(row.getId()),
                    parent,
                    id(row.getCreatedById()),
                    row.getCreatedAt(),
                    row.getUpdatedAt(),
                    text,
                    anchor,
                    row.getResolvedAt(),
                    row.getResolvedAt() == null || row.getResolvedById() == null ? null : id(row.getResolvedById())));
        }
        for (var comment : result) {
            if (comment.parent() != null && !roots.contains(comment.parent())) throw invalid();
        }
        return List.copyOf(result);
    }

    static String textOf(@Nullable Object data) {
        if (!(data instanceof Map<?, ?> doc) || !"doc".equals(doc.get("type"))) throw invalid();
        var text = new StringBuilder();
        append(doc, text, 0);
        return text.toString().strip();
    }

    /** Read text nodes, never attributes, mentions, attachments or reaction identities. */
    private static void append(Object value, StringBuilder text, int depth) {
        if (depth > 24 || !(value instanceof Map<?, ?> node) || !(node.get("type") instanceof String type))
            throw invalid();
        if (type.equals("text")) {
            if (!(node.get("text") instanceof String words)) throw invalid();
            text.append(words);
        } else if (type.equals("hard_break") || type.equals("hardBreak")) {
            text.append('\n');
        } else if (node.get("content") instanceof List<?> children) {
            for (var child : children) {
                if (child == null) throw invalid();
                append(child, text, depth + 1);
            }
            if (type.equals("paragraph")) text.append('\n');
        } else if (node.containsKey("content") || type.equals("doc")) throw invalid();
        if (text.length() > 65536) throw invalid();
    }

    private static String id(@Nullable String value) {
        if (value == null || value.isBlank() || value.length() > 64 || value.indexOf(0) >= 0) throw invalid();
        return value;
    }

    private static OutlineApiException invalid() {
        return new OutlineApiException("Outline returned incomplete document activity");
    }
}
