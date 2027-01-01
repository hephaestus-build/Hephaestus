package de.tum.cit.aet.hephaestus.platform.web.ratelimit;

import io.github.bucket4j.BucketConfiguration;
import java.time.Duration;

/**
 * A single token-bucket limit: {@code capacity} requests per {@code period}.
 *
 * @param capacity Most requests that one key may send within one period. Must be at least 1.
 * @param period   Refill window of the limit. Must be positive.
 */
public record BucketLimit(long capacity, Duration period) {
    public BucketLimit {
        if (capacity < 1) {
            throw new IllegalArgumentException("rate-limit capacity must be >= 1, got: " + capacity);
        }
        if (period == null || period.isZero() || period.isNegative()) {
            throw new IllegalArgumentException("rate-limit period must be positive, got: " + period);
        }
    }

    /**
     * This limit as a Bucket4j configuration: one bandwidth with an interval refill, so a caller
     * gets a fresh budget each window rather than a trickle. Every limiter in the instance builds
     * its buckets from here, so two limits with the same numbers behave the same way.
     */
    public BucketConfiguration bucketConfiguration() {
        return BucketConfiguration.builder()
                .addLimit(limit -> limit.capacity(capacity).refillIntervally(capacity, period))
                .build();
    }
}
