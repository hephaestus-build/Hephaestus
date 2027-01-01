package de.tum.cit.aet.hephaestus.context.commands.spi;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** A note to post. {@code provenance} is the signed record of {@code body}; {@code null} for a note without one. */
public record InlineComment(
        UUID copyId,
        CommentAnchor anchor,
        String body,
        String writeKey,
        String writeMarker,
        @Nullable String provenance) {
    public InlineComment(UUID copyId, CommentAnchor anchor, String body, String writeKey, String writeMarker) {
        this(copyId, anchor, body, writeKey, writeMarker, null);
    }

    public InlineComment {

        if (writeKey.isBlank()) throw new IllegalArgumentException("Note write key is blank");
        if (writeMarker.isBlank()) throw new IllegalArgumentException("Note write marker is blank");
    }
}
