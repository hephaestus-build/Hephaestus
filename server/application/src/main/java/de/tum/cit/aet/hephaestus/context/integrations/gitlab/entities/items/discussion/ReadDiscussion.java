package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabFieldUtils;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A discussion of a merge request as a GraphQL answer gives it.
 *
 * @param resolved null where the answer does not say
 */
record ReadDiscussion(
        String nativeId,
        @Nullable Boolean resolved,
        @Nullable GitLabUserLookup resolvedBy,
        @Nullable Instant resolvedAt,
        List<ReadNote> notes) {

    /** The discussion, or null where the answer gives no id or no notes. */
    @SuppressWarnings("unchecked")
    static @Nullable ReadDiscussion from(Map<String, Object> node) {
        if (!(node.get("id") instanceof String id)
                || !(node.get("notes") instanceof Map<?, ?> notes)
                || !(notes.get("nodes") instanceof List<?> nodes)
                || nodes.isEmpty()) return null;
        return new ReadDiscussion(
                id,
                node.get("resolved") instanceof Boolean resolved ? resolved : null,
                node.get("resolvedBy") instanceof Map<?, ?> user
                        ? GitLabUserLookup.from((Map<String, Object>) user)
                        : null,
                BaseGitLabProcessor.parseGitLabTimestamp(GitLabFieldUtils.asString(node.get("resolvedAt"))),
                nodes.stream()
                        .map(note -> ReadNote.from((Map<String, Object>) note))
                        .toList());
    }

    /** The place of the first note that has one. A reply can omit its own. Null for a general discussion. */
    @Nullable
    NotePosition position() {
        return notes.stream()
                .map(ReadNote::position)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }
}
