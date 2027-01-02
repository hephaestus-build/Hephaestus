package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCommand;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The head and visibility reported with a comment, checked against the parent in the write transaction. */
public record CommentRead(@Nullable String head, boolean publicNote, long connectionId) {
    public static final CommentRead UNCONFIRMED = new CommentRead(null, false, 0L);

    private static final Logger log = LoggerFactory.getLogger(CommentRead.class);

    public boolean canRecover(
            long commentId,
            @Nullable String body,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            @Nullable String storedHead) {
        if (!ReviewCommand.matches(body)) return false;
        String reason;
        if (connectionId <= 0) reason = "connectionUnknown";
        else if (!publicNote) reason = "visibilityUnknown";
        else if (!ReviewCommand.matchesNewlySynced(body, createdAt, updatedAt)) reason = "editNotExcluded";
        else if (head == null || head.isBlank() || !head.equals(storedHead)) reason = "headNotConfirmed";
        else return true;
        log.info("Review command skipped: reason={}, commentId={}", reason, commentId);
        return false;
    }
}
