package de.tum.cit.aet.hephaestus.learning.material;

import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import java.io.Serial;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** The draft is not the one that the admin edited. */
public class StaleDraftException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    public enum Reason {
        CHANGED,
        GONE
    }

    private final Reason reason;

    private final transient @Nullable AccountRefDTO updatedBy;

    private final @Nullable Instant updatedAt;

    StaleDraftException(Reason reason, @Nullable AccountRefDTO updatedBy, @Nullable Instant updatedAt) {
        this(reason, updatedBy, updatedAt, null);
    }

    private StaleDraftException(
            Reason reason,
            @Nullable AccountRefDTO updatedBy,
            @Nullable Instant updatedAt,
            @Nullable StaleDraftException cause) {
        super(
                reason == Reason.GONE
                        ? "The draft is gone. Somebody published or discarded it."
                        : "Somebody saved this draft after you opened it.",
                cause);
        this.reason = reason;
        this.updatedBy = updatedBy;
        this.updatedAt = updatedAt;
    }

    /** The same refusal for a reader that learns no names. */
    public static StaleDraftException withoutPerson(StaleDraftException stale) {
        return new StaleDraftException(stale.reason, null, stale.updatedAt, stale);
    }

    public Reason reason() {
        return reason;
    }

    public @Nullable AccountRefDTO updatedBy() {
        return updatedBy;
    }

    public @Nullable Instant updatedAt() {
        return updatedAt;
    }
}
