package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A comment on a line or a file of a change that everybody who reads the change can read.
 *
 * @param line null when the comment is on no line of the current diff
 * @param side null when the tool does not say it
 * @param commit the commit that the author commented on
 * @param position where the comment is in {@code commit}; null when it is on no line there
 */
public record StoredLineComment(
        long id,
        long nativeId,
        @Nullable InThread thread,
        @Nullable Parent parent,
        String path,
        @Nullable Integer line,
        @Nullable Side side,
        @Nullable Boolean outdated,
        @Nullable String commit,
        @Nullable Position position,
        @Nullable ProviderUser author,
        @Nullable String body,
        boolean authoredTextErased,
        @Nullable Instant createdAt,
        @Nullable Instant updatedAt) {
    /** {@code LEFT} is a line of the base, {@code RIGHT} a line of the head. */
    public enum Side {
        LEFT,
        RIGHT
    }

    /** @param key the id that the tool gives the thread */
    public record InThread(
            long id,
            @Nullable String key,
            boolean resolved,
            @Nullable Instant resolvedAt) {}

    /** The comment that this one answers. */
    public record Parent(
            long id,
            long nativeId,
            @Nullable ProviderUser author,
            @Nullable String body) {}

    public record Position(
            @Nullable Integer startLine,
            int line,
            @Nullable Side startSide,
            @Nullable Side side) {}
}
