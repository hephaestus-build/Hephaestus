package de.tum.cit.aet.hephaestus.notifications.delivery.email;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.web.ratelimit.BucketResolver;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.github.bucket4j.Bucket;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;

class EmailRateLimiterTest extends BaseUnitTest {
    @Test
    void shouldShareCapacityAcrossSendersAndReserveEssentialAttempts() {
        var store = new ConcurrentHashMap<String, Bucket>();
        BucketResolver buckets = (key, config) -> store.computeIfAbsent(
                key,
                ignored -> Bucket.builder().addLimit(config.getBandwidths()[0]).build());
        var first = new EmailRateLimiter(buckets, new EmailRateLimitProperties(3, 2));
        var second = new EmailRateLimiter(buckets, new EmailRateLimitProperties(3, 2));
        assertThat(first.acquire(true)).isInstanceOf(EmailRateLimiter.Permit.class);
        assertThat(second.acquire(true)).isInstanceOf(EmailRateLimiter.Permit.class);
        assertThat(first.acquire(true))
                .as("waits until the optional budget refills")
                .isInstanceOfSatisfying(
                        EmailRateLimiter.Deferred.class,
                        wait -> assertThat(wait.refill())
                                .isGreaterThanOrEqualTo(
                                        Duration.ofNanos(Objects.requireNonNull(store.get("email:shared"))
                                                .estimateAbilityToConsume(1)
                                                .getNanosToWaitForRefill())));
        assertThat(second.acquire(false)).isInstanceOf(EmailRateLimiter.Permit.class);
        assertThat(first.acquire(false)).isInstanceOf(EmailRateLimiter.Deferred.class);
    }

    @Test
    void shouldWithholdWhenCapacityStoreIsUnavailable() {
        var limiter = new EmailRateLimiter(
                (key, config) -> {
                    throw new IllegalStateException("store offline");
                },
                new EmailRateLimitProperties(3, 2));
        assertThat(limiter.acquire(false)).isEqualTo(new EmailRateLimiter.Deferred(EmailRateLimiter.UNKNOWN_REFILL));
        assertThat(limiter.acquire(true)).isEqualTo(new EmailRateLimiter.Deferred(EmailRateLimiter.UNKNOWN_REFILL));
    }
}
