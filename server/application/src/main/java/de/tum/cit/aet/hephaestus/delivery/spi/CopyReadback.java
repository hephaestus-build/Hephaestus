package de.tum.cit.aet.hephaestus.delivery.spi;

import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** What the provider shows for one retained copy, after its item, author and marker were checked. */
public record CopyReadback(
        UUID copyId,
        Status status,
        @Nullable String body,
        @Nullable String renderedBody,
        @Nullable FeedbackAnchor anchor,
        boolean resolved,
        boolean outdated) {
    public enum Status {
        FOUND,
        /** The provider moved the note and still identifies the posted range. The anchor is that original range. */
        MOVED_BY_PROVIDER,
        GONE,
        NOT_OWNED,
        /** The recorded note is there, and another account than the reading one wrote it. */
        WRITTEN_BY_ANOTHER_ACCOUNT,
        HUMAN_EDITED,
        UNAVAILABLE;

        public boolean confirmed() {
            return this == FOUND || this == MOVED_BY_PROVIDER;
        }
    }

    public CopyReadback {
        Objects.requireNonNull(copyId);
        Objects.requireNonNull(status);
        if (status.confirmed() && (body == null || renderedBody == null))
            throw new IllegalArgumentException("A readback needs the provider's text and rendering");
        if (status == Status.MOVED_BY_PROVIDER && (anchor == null || !anchor.ranged()))
            throw new IllegalArgumentException("A moved note needs its posted range");
        if (!status.confirmed() && (body != null || renderedBody != null || anchor != null))
            throw new IllegalArgumentException("An unverified copy supplies no content");
    }

    public boolean allowsEdit() {
        return !resolved && (status == Status.MOVED_BY_PROVIDER || (status == Status.FOUND && !outdated));
    }

    public static CopyReadback refused(UUID copyId, Status status) {
        return new CopyReadback(copyId, status, null, null, null, false, false);
    }
}
