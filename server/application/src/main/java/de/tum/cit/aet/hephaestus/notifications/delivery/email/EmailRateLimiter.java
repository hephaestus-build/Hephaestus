package de.tum.cit.aet.hephaestus.notifications.delivery.email;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.ratelimit.BucketLimit;
import de.tum.cit.aet.hephaestus.platform.web.ratelimit.BucketResolver;
import io.github.bucket4j.Bucket;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Shared attempt budgets reserve capacity for essential mail. */
@Component
@ConditionalOnServerRole
public class EmailRateLimiter {
    private static final Logger log = LoggerFactory.getLogger(EmailRateLimiter.class);

    /** How long to wait when the budget store cannot say when it refills. */
    static final Duration UNKNOWN_REFILL = Duration.ofMinutes(1);

    private final BucketResolver buckets;
    private final EmailRateLimitProperties properties;

    public EmailRateLimiter(BucketResolver buckets, EmailRateLimitProperties properties) {
        this.buckets = buckets;
        this.properties = properties;
    }

    sealed interface Admission {}

    record Deferred(Duration refill) implements Admission {}

    record Permit(Bucket bucket) implements Admission {
        void release() {
            try {
                bucket.addTokens(1);
            } catch (RuntimeException failure) {
                log.warn(
                        "email: could not return unused capacity cause={}",
                        failure.getClass().getName());
            }
        }
    }

    // Only essential mail can draw from the reserve, even when the buckets refill at different times.
    Admission acquire(boolean optional) {
        try {
            if (optional) return consume("email:shared", properties.optional());
            var reserved = consume("email:reserved", properties.reserved());
            if (reserved instanceof Permit) return reserved;
            var shared = consume("email:shared", properties.optional());
            if (shared instanceof Deferred second && second.refill().compareTo(((Deferred) reserved).refill()) > 0) {
                return reserved;
            }
            return shared;
        } catch (RuntimeException failure) {
            log.warn(
                    "email: capacity store unavailable cause={}",
                    failure.getClass().getName());
            return new Deferred(UNKNOWN_REFILL);
        }
    }

    private Admission consume(String key, BucketLimit limit) {
        var bucket = buckets.resolve(key, limit.bucketConfiguration());
        var probe = bucket.tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) return new Permit(bucket);
        return new Deferred(Duration.ofNanos(probe.getNanosToWaitForRefill()).plusSeconds(1));
    }
}
