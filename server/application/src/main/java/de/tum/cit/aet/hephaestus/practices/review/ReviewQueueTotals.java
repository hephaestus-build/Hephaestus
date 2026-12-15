package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.practices.spi.ReviewQueueSnapshot;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * The queue as health reads it. {@code all} counts every review and decides a stall, so a hidden team review
 * counts. {@code oldestReadableWaitingSince} is the oldest wait among the reviews that the reader may read.
 * It is null when none of them waits. It never names a hidden team review (ADR 0125 decision 14).
 */
public record ReviewQueueTotals(
        ReviewQueueSnapshot all, @Nullable Instant oldestReadableWaitingSince) {}
