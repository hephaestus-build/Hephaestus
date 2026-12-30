package de.tum.cit.aet.hephaestus.connections.provider.outline.client;

import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Comment;
import de.tum.cit.aet.hephaestus.connections.contract.outline.OutlineContent.Revision;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineApiException;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineComment;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineRevision;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Only the document requested by the grant can own a page. An invalid page proves no absence. */
final class OutlineActivity {
    private OutlineActivity() {}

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

    static List<Comment> comments(String document, List<OutlineComment> rows) {
        var result = new ArrayList<Comment>();
        var roots = new HashSet<String>();
        int remaining = 1_048_576;
        for (var row : rows) {
            if (!document.equals(row.getDocumentId())
                    || row.getCreatedAt() == null
                    || row.getUpdatedAt() == null
                    || row.getUpdatedAt().isBefore(row.getCreatedAt())) throw invalid();
            var text = new StringBuilder();
            if (!(row.getData() instanceof Map<?, ?> doc) || !"doc".equals(doc.get("type"))) throw invalid();
            append(doc, text, 0);
            var parent = row.getParentCommentId();
            if (parent == null) roots.add(id(row.getId()));
            String anchor = row.getAnchorText();
            if (anchor != null && (anchor.isBlank() || anchor.length() > 4096)) anchor = null;
            remaining -= text.length() + (anchor == null ? 0 : anchor.length());
            if (remaining < 0 || text.indexOf("\u0000") >= 0 || (anchor != null && anchor.indexOf(0) >= 0))
                throw invalid();
            result.add(new Comment(
                    id(row.getId()),
                    parent,
                    id(row.getCreatedById()),
                    row.getCreatedAt(),
                    row.getUpdatedAt(),
                    text.toString().strip(),
                    anchor,
                    row.getResolvedAt(),
                    row.getResolvedAt() == null || row.getResolvedById() == null ? null : id(row.getResolvedById())));
        }
        for (var comment : result) {
            if (comment.parent() != null && !roots.contains(comment.parent())) throw invalid();
        }
        return List.copyOf(result);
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
