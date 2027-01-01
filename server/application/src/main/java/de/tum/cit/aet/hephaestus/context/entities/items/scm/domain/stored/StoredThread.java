package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** @param comments those that everybody who reads the change can read */
public record StoredThread(
        long id,
        @Nullable String path,
        @Nullable Integer line,
        boolean resolved,
        @Nullable String resolvedBy,
        @Nullable Instant resolvedAt,
        @Nullable Boolean outdated,
        @Nullable Instant createdAt,
        List<Comment> comments) {
    public StoredThread {
        comments = List.copyOf(comments);
    }

    public record Comment(long nativeId, @Nullable String body) {}
}
