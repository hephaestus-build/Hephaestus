package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.BaseGitLabProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabFieldUtils;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabNoteProcessor.NoteData;
import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A note as a GraphQL answer gives it.
 *
 * @param nativeId null where the answer names no readable id: such a note is missing, never handled
 * @param stated whether the answer says of the note that it is neither internal nor a system note
 */
record ReadNote(
        @Nullable Long nativeId,
        @Nullable String body,
        @Nullable String webUrl,
        @Nullable GitLabUserLookup author,
        @Nullable Instant createdAt,
        @Nullable Instant updatedAt,
        @Nullable NotePosition position,
        boolean system,
        boolean internal,
        boolean stated) {

    @SuppressWarnings("unchecked")
    static ReadNote from(Map<String, Object> node) {
        return new ReadNote(
                numericId(node.get("id")),
                GitLabFieldUtils.asString(node.get("body")),
                GitLabFieldUtils.asString(node.get("url")),
                node.get("author") instanceof Map<?, ?> author
                        ? GitLabUserLookup.from((Map<String, Object>) author)
                        : null,
                BaseGitLabProcessor.parseGitLabTimestamp(GitLabFieldUtils.asString(node.get("createdAt"))),
                BaseGitLabProcessor.parseGitLabTimestamp(GitLabFieldUtils.asString(node.get("updatedAt"))),
                NotePosition.read(node.get("position")),
                Boolean.TRUE.equals(node.get("system")),
                Boolean.TRUE.equals(node.get("internal")),
                Boolean.FALSE.equals(node.get("system")) && Boolean.FALSE.equals(node.get("internal")));
    }

    boolean isComment() {
        return !system && !internal;
    }

    @Nullable
    Long authorId() {
        return GitLabUserService.userId(author);
    }

    /** @param root the place of the discussion, for a reply that names none of its own */
    NoteData data(long id, @Nullable String discussionId, @Nullable NotePosition root) {
        // GraphQL gives the current place, which follows the diff, and not the commit that the note was written on.
        return new NoteData(
                id, body, webUrl, authorId(), createdAt, updatedAt, discussionId, position != null ? position : root);
    }

    CommentRead read(@Nullable String head, long connectionId) {
        return new CommentRead(head, stated, connectionId);
    }

    private static @Nullable Long numericId(@Nullable Object globalId) {
        if (!(globalId instanceof String id)) return null;
        try {
            return GitLabSyncConstants.extractNumericId(id);
        } catch (IllegalArgumentException unreadable) {
            return null;
        }
    }
}
