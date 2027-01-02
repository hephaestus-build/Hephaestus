package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A recent sync window that one run could not read to its end.
 *
 * @param resumeCursor where the next run resumes the provider's newest-first list
 * @param startedAt    when the window started; the watermark moves here once the window is read
 */
public record RecentWindow(String resumeCursor, Instant startedAt) {
    /** The window as it is stored, or null if none is open. */
    public static @Nullable RecentWindow of(@Nullable String cursor, @Nullable Instant startedAt) {
        return cursor == null || startedAt == null ? null : new RecentWindow(cursor, startedAt);
    }
}
