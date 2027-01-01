package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabFieldUtils;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The place of a note on the changes. A note on a removed line has only an old line. A note whose lines a later push
 * dropped has none.
 */
public record NotePosition(
        @Nullable String oldPath,
        @Nullable String newPath,
        @Nullable Integer oldLine,
        @Nullable Integer newLine,
        @Nullable String headSha,
        @Nullable Map<String, Object> lineRange) {

    /** The {@code position} of a note webhook, or null for a note on the whole merge request. */
    @SuppressWarnings("unchecked")
    static @Nullable NotePosition delivered(@Nullable Object position) {
        if (!(position instanceof Map<?, ?> given)) return null;
        return new NotePosition(
                GitLabFieldUtils.asString(given.get("old_path")),
                GitLabFieldUtils.asString(given.get("new_path")),
                GitLabFieldUtils.toInteger(given.get("old_line")),
                GitLabFieldUtils.toInteger(given.get("new_line")),
                GitLabFieldUtils.asString(given.get("head_sha")),
                given.get("line_range") instanceof Map<?, ?> range ? (Map<String, Object>) range : null);
    }

    /** The {@code position} of a GraphQL note, or null for a note on the whole merge request. */
    static @Nullable NotePosition read(@Nullable Object position) {
        if (!(position instanceof Map<?, ?> given)) return null;
        String oldPath = GitLabFieldUtils.asString(given.get("oldPath"));
        String newPath = GitLabFieldUtils.asString(given.get("newPath"));
        return new NotePosition(
                oldPath,
                newPath == null && oldPath == null ? GitLabFieldUtils.asString(given.get("filePath")) : newPath,
                GitLabFieldUtils.toInteger(given.get("oldLine")),
                GitLabFieldUtils.toInteger(given.get("newLine")),
                given.get("diffRefs") instanceof Map<?, ?> refs ? GitLabFieldUtils.asString(refs.get("headSha")) : null,
                null);
    }
}
