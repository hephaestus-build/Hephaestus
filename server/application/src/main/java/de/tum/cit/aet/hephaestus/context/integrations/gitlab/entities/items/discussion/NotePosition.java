package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabFieldUtils;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The place of a note on the changes. A note on a removed line has only an old line. A note whose lines a later push
 * dropped has none. The start is the first line of a note on more than one line. GraphQL does not tell it.
 */
public record NotePosition(
        @Nullable String oldPath,
        @Nullable String newPath,
        @Nullable Integer oldLine,
        @Nullable Integer newLine,
        @Nullable String headSha,
        @Nullable Integer startOldLine,
        @Nullable Integer startNewLine) {

    /** The {@code position} of a note webhook, or null for a note on the whole merge request. */
    public static @Nullable NotePosition delivered(@Nullable Object position) {
        if (!(position instanceof Map<?, ?> given)) return null;
        var start = given.get("line_range") instanceof Map<?, ?> range && range.get("start") instanceof Map<?, ?> line
                ? line
                : Map.of();
        return new NotePosition(
                GitLabFieldUtils.asString(given.get("old_path")),
                GitLabFieldUtils.asString(given.get("new_path")),
                line(given.get("old_line")),
                line(given.get("new_line")),
                GitLabFieldUtils.asString(given.get("head_sha")),
                line(start.get("old_line")),
                line(start.get("new_line")));
    }

    /** The {@code position} of a GraphQL note, or null for a note on the whole merge request. */
    static @Nullable NotePosition read(@Nullable Object position) {
        if (!(position instanceof Map<?, ?> given)) return null;
        String oldPath = GitLabFieldUtils.asString(given.get("oldPath"));
        String newPath = GitLabFieldUtils.asString(given.get("newPath"));
        return new NotePosition(
                oldPath,
                newPath == null && oldPath == null ? GitLabFieldUtils.asString(given.get("filePath")) : newPath,
                line(given.get("oldLine")),
                line(given.get("newLine")),
                given.get("diffRefs") instanceof Map<?, ?> refs ? GitLabFieldUtils.asString(refs.get("headSha")) : null,
                null,
                null);
    }

    private static @Nullable Integer line(@Nullable Object value) {
        if (!(value instanceof Number || value instanceof String)) return null;
        try {
            int line = Integer.parseInt(value.toString());
            return line > 0 ? line : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
