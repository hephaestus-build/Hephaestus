package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewQueueSnapshot;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * The queue as health reads it. {@code all} counts every review and decides a stall, so a hidden team review
 * counts. {@code oldestReadableWaitingSince} is the oldest wait among the reviews that the reader may read.
 * It is null when none of them waits. It excludes hidden team reviews and other admins' trials (ADR 0125 and ADR 0118).
 */
public record ReviewQueueTotals(
        ReviewQueueSnapshot all, @Nullable Instant oldestReadableWaitingSince) {}
