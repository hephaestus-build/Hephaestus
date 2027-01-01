package de.tum.cit.aet.hephaestus.context.connections.integrations.calls;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.TransientFailures;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.retry.RetryListener;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryState;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.core.retry.Retryable;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;
import reactor.util.retry.Retry;

/**
 * The one place that repeats a read of a provider: at most {@value #ATTEMPTS} attempts, after an outage or a broken
 * connection. It never repeats after a limit, because the job waits for that one, and never after an answer. A write must
 * not pass through here: it may have arrived.
 *
 * <p>The attempts and the waits between them share one end time, so that repeats never hold a caller for longer than it
 * asked for.
 */
@Component
public class ProviderReads {
    private static final Logger log = LoggerFactory.getLogger(ProviderReads.class);
    private static final int ATTEMPTS = 3;

    private final Duration firstWait;

    @Autowired
    public ProviderReads() {
        this(Duration.ofSeconds(1));
    }

    ProviderReads(Duration firstWait) {
        this.firstWait = firstWait;
    }

    /**
     * @param api what the log names when the read repeats, such as "GitHub REST". No value of the request
     * @param atMost for all attempts together with the waits between them. When the next wait would pass this time, the
     *     read ends with its last failure
     * @param beforeEach whether the call may still be made, checked before each attempt: is the grant current, must the
     *     limit wait? What it throws ends the read, also when it is an outage
     * @param wholeCall the request together with its whole body, in the time that is left. It stores nothing
     */
    public <T extends @Nullable Object> T read(
            String api, Duration atMost, Runnable beforeEach, Function<Duration, T> wholeCall) {
        long end = System.nanoTime() + atMost.toNanos();
        var allowed = new AtomicBoolean();
        var retry = new RetryTemplate(RetryPolicy.builder()
                .maxRetries(ATTEMPTS - 1)
                .delay(firstWait)
                .multiplier(2)
                .jitter(firstWait.dividedBy(2))
                .timeout(atMost)
                .predicate(failure -> allowed.get() && isOutage(failure))
                .build());
        retry.setRetryListener(new RetryListener() {
            @Override
            public void beforeRetry(RetryPolicy policy, Retryable<?> read, RetryState state) {
                logRepeat(api, state.getRetryCount(), state.getLastException());
            }
        });
        return retry.invoke(() -> {
            allowed.set(false);
            beforeEach.run();
            allowed.set(true);
            // A timeout of zero is no valid timeout.
            return wholeCall.apply(Duration.ofNanos(Math.max(1_000_000, end - System.nanoTime())));
        });
    }

    /**
     * As {@link #read}, for a client that answers with a {@code Mono}. A repeat runs on a thread that may block, because
     * the call can need a new token.
     *
     * @param wholeCall whether the call may still be made, then the request together with its whole body
     */
    public <T> Mono<T> readAsync(String api, Duration atMost, Function<Duration, Mono<T>> wholeCall) {
        return Mono.defer(() -> {
            // The clock of the scheduler, so that a test can use virtual time.
            Scheduler scheduler = Schedulers.boundedElastic();
            long end = scheduler.now(TimeUnit.MILLISECONDS) + atMost.toMillis();
            Supplier<Duration> left = () -> Duration.ofMillis(Math.max(1, end - scheduler.now(TimeUnit.MILLISECONDS)));
            // A repeat runs on a thread without an organization, and it can read a token.
            var call = OrganizationJobs.captureSupplier(
                    () -> wholeCall.apply(left.get()).timeout(left.get(), scheduler));
            return Mono.defer(call)
                    .retryWhen(Retry.from(signals -> signals.concatMap(signal -> {
                        Throwable failure = signal.failure();
                        long repeats = signal.totalRetries();
                        Duration wait = firstWait.multipliedBy(1L << repeats);
                        if (repeats >= ATTEMPTS - 1 || !isOutage(failure) || wait.compareTo(left.get()) >= 0) {
                            return Mono.error(failure);
                        }
                        logRepeat(api, repeats + 1, failure);
                        return Mono.delay(wait, scheduler);
                    })));
        });
    }

    private static void logRepeat(String api, long attempt, Throwable failure) {
        log.warn(
                "Provider read repeats: api={}, attempt={}, error={}",
                api,
                attempt,
                failure.getClass().getSimpleName());
    }

    private static boolean isOutage(Throwable failure) {
        if (isLimit(failure)) return false;
        // A connection that breaks inside the body arrives as a plain IOException.
        return TransientFailures.isTransient(failure) || ProviderReply.causeOf(failure, IOException.class) != null;
    }

    /** Also the refusal as the provider sent it, for a client that did not turn it into a wait. */
    private static boolean isLimit(Throwable failure) {
        if (ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class) != null) return true;
        var refusal = ProviderReply.refusalOf(failure);
        return refusal != null
                && ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now())
                        instanceof ProviderReply.Throttled;
    }
}
