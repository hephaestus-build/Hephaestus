package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.metrics.GitLabMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.FieldAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.web.reactive.function.client.WebClientRequestException;

/**
 * Classifies GitLab API exceptions into actionable categories for retry decisions.
 */
@Component
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabExceptionClassifier {

    private static final Logger log = LoggerFactory.getLogger(GitLabExceptionClassifier.class);

    /**
     * Error categories for GitLab API exceptions.
     * Matches GitHub's categories for consistent handling across providers.
     */
    public enum Category {
        RETRYABLE,
        RATE_LIMITED,
        NOT_FOUND,
        /** GitLab refuses the credential itself. Says nothing about a project. */
        AUTH_ERROR,
        /** GitLab accepts the credential and refuses this one read. Says nothing about the credential. */
        FORBIDDEN,
        CLIENT_ERROR,
        UNKNOWN,
    }

    public record ClassificationResult(
            Category category,
            @Nullable Instant rateLimitResetAt,
            @Nullable Duration suggestedWait,
            String message) {
        public static ClassificationResult of(Category category, String message) {
            return new ClassificationResult(category, null, null, message);
        }

        public static ClassificationResult rateLimited(Instant resetAt, String message) {
            Duration wait = Duration.between(Instant.now(), resetAt);
            if (wait.isNegative()) {
                wait = Duration.ofSeconds(60);
            }
            return new ClassificationResult(Category.RATE_LIMITED, resetAt, wait, message);
        }

        public static ClassificationResult rateLimited(Duration suggestedWait, String message) {
            return new ClassificationResult(
                    Category.RATE_LIMITED, Instant.now().plus(suggestedWait), suggestedWait, message);
        }
    }

    private final Counter retryableCounter;
    private final Counter rateLimitedCounter;
    private final Counter notFoundCounter;
    private final Counter authErrorCounter;
    private final Counter forbiddenCounter;
    private final Counter clientErrorCounter;
    private final Counter unknownCounter;

    public GitLabExceptionClassifier(MeterRegistry meterRegistry) {
        this.retryableCounter = Counter.builder(GitLabMetrics.GITLAB_SYNC_ERRORS_TOTAL)
                .tag("category", "retryable")
                .register(meterRegistry);
        this.rateLimitedCounter = Counter.builder(GitLabMetrics.GITLAB_SYNC_ERRORS_TOTAL)
                .tag("category", "rate_limited")
                .register(meterRegistry);
        this.notFoundCounter = Counter.builder(GitLabMetrics.GITLAB_SYNC_ERRORS_TOTAL)
                .tag("category", "not_found")
                .register(meterRegistry);
        this.authErrorCounter = Counter.builder(GitLabMetrics.GITLAB_SYNC_ERRORS_TOTAL)
                .tag("category", "auth_error")
                .register(meterRegistry);
        this.forbiddenCounter = Counter.builder(GitLabMetrics.GITLAB_SYNC_ERRORS_TOTAL)
                .tag("category", "forbidden")
                .register(meterRegistry);
        this.clientErrorCounter = Counter.builder(GitLabMetrics.GITLAB_SYNC_ERRORS_TOTAL)
                .tag("category", "client_error")
                .register(meterRegistry);
        this.unknownCounter = Counter.builder(GitLabMetrics.GITLAB_SYNC_ERRORS_TOTAL)
                .tag("category", "unknown")
                .register(meterRegistry);
    }

    public Category classify(Throwable e) {
        return classifyWithDetails(e).category();
    }

    public ClassificationResult classifyWithDetails(Throwable e) {
        ClassificationResult result = doClassify(e);
        incrementCounter(result.category());

        if (log.isDebugEnabled()) {
            log.debug(
                    "Classified exception: category={}, type={}, message={}",
                    result.category(),
                    e != null ? e.getClass().getSimpleName() : "null",
                    result.message());
        }

        return result;
    }

    public boolean isRetryable(Throwable e) {
        Category category = classify(e);
        return category == Category.RETRYABLE || category == Category.RATE_LIMITED;
    }

    @Nullable
    public ClassificationResult classifyGraphQlResponse(@Nullable ClientGraphQlResponse response) {
        if (response == null || response.getErrors().isEmpty()) return null;
        var signal = ProviderReply.graphQlSignal(response, null, error -> false);
        var result = classifyReply(signal);
        incrementCounter(result.category());
        return result;
    }

    private static ClassificationResult classifyReply(ProviderReply.Signal signal) {
        ProviderReply reply = ProviderReply.classify(signal, Instant.now());
        String summary = signal.summary(reply);
        return switch (reply) {
            case ProviderReply.Throttled throttle -> ClassificationResult.rateLimited(throttle.until(), summary);
            case ProviderReply.NotFound ignored -> ClassificationResult.of(Category.NOT_FOUND, summary);
            case ProviderReply.AuthLost ignored -> ClassificationResult.of(Category.AUTH_ERROR, summary);
            case ProviderReply.Forbidden ignored -> ClassificationResult.of(Category.FORBIDDEN, summary);
            case ProviderReply.Failed failed ->
                ClassificationResult.of(
                        switch (failed.kind()) {
                            case SERVER, TIMEOUT -> Category.RETRYABLE;
                            case CLIENT, RESOURCE_LIMIT -> Category.CLIENT_ERROR;
                            case UNKNOWN -> Category.UNKNOWN;
                        },
                        summary);
            case ProviderReply.Ok ignored -> ClassificationResult.of(Category.UNKNOWN, summary);
        };
    }

    private ClassificationResult doClassify(Throwable e) {
        if (e == null) {
            return ClassificationResult.of(Category.UNKNOWN, "Null exception");
        }

        // Unwrap common wrapper exceptions
        Throwable cause = e;
        if (e.getCause() != null
                && (e instanceof RuntimeException
                        || e.getClass().getName().contains("CompletionException")
                        || e.getClass().getName().contains("ExecutionException"))) {
            cause = e.getCause();
        }

        // GitLabSyncException — invalid GraphQL response
        if (cause instanceof GitLabSyncException) {
            return ClassificationResult.of(Category.RETRYABLE, "GitLab sync error: " + type(cause));
        }

        // Database deadlocks
        if (isDeadlockException(cause)) {
            return ClassificationResult.of(
                    Category.RETRYABLE, "Database deadlock detected - will retry: " + type(cause));
        }

        if (cause instanceof UnexpectedRollbackException) {
            return ClassificationResult.of(
                    Category.RETRYABLE, "Transaction rollback detected - will retry: " + type(cause));
        }

        var throttle = ProviderReply.causeOf(e, ProviderReply.ThrottleException.class);
        if (throttle != null) {
            return ClassificationResult.rateLimited(throttle.until(), "Provider rate limit");
        }
        var refusal = ProviderReply.refusalOf(e);
        if (refusal != null) return classifyReply(ProviderReply.signalOf(refusal));

        // Network errors before response
        if (cause instanceof WebClientRequestException) {
            return classifyNetworkException(cause.getCause() != null ? cause.getCause() : cause);
        }

        if (isTimeoutException(cause)) {
            return ClassificationResult.of(Category.RETRYABLE, "Timeout: " + type(cause));
        }

        if (isNetworkException(cause)) {
            return classifyNetworkException(cause);
        }

        if (cause instanceof IOException) {
            return ClassificationResult.of(Category.RETRYABLE, "IO error: " + type(cause));
        }

        var fieldFailure = ProviderReply.causeOf(e, FieldAccessException.class);
        if (fieldFailure != null) return classifyReply(ProviderReply.signalOf(fieldFailure));

        return ClassificationResult.of(Category.UNKNOWN, "Unclassified: " + type(cause));
    }

    private ClassificationResult classifyNetworkException(Throwable e) {
        return ClassificationResult.of(Category.RETRYABLE, "Network error: " + type(e));
    }

    /**
     * The summary is logged by every sync service, so it names a failure by its HTTP status, GraphQL error type or
     * exception class only. Provider, client and driver texts quote request URIs, private repository and user
     * names and rejected row values; the classification above reads them but never repeats them.
     */
    private static String type(Throwable e) {
        return e.getClass().getSimpleName();
    }

    private boolean isDeadlockException(Throwable e) {
        Throwable current = e;
        while (current != null) {
            String className = current.getClass().getName();
            String message = current.getMessage();

            if (className.contains("CannotAcquireLockException")
                    || className.contains("LockAcquisitionException")
                    || className.contains("DeadlockLoserDataAccessException")) {
                return true;
            }

            if ((className.contains("SQLException") || className.contains("PSQLException"))
                    && message != null
                    && (message.contains("deadlock detected") || message.contains("40P01"))) {
                return true;
            }

            if (message != null && message.toLowerCase(Locale.ROOT).contains("deadlock")) return true;

            current = current.getCause();
        }
        return false;
    }

    private boolean isTimeoutException(Throwable e) {
        if (e instanceof TimeoutException || e instanceof SocketTimeoutException) return true;
        String className = e.getClass().getName();
        return (className.contains("TimeoutException")
                || className.contains("ReadTimeoutException")
                || className.contains("WriteTimeoutException"));
    }

    private boolean isNetworkException(Throwable e) {
        if (e instanceof ConnectException || e instanceof SocketException || e instanceof UnknownHostException) {
            return true;
        }
        String className = e.getClass().getName();
        return (className.contains("PrematureCloseException")
                || className.contains("AbortedException")
                || className.contains("ConnectionException")
                || className.contains("ConnectionReset")
                || className.contains("GraphQlTransportException"));
    }

    private void incrementCounter(Category category) {
        switch (category) {
            case RETRYABLE -> retryableCounter.increment();
            case RATE_LIMITED -> rateLimitedCounter.increment();
            case NOT_FOUND -> notFoundCounter.increment();
            case AUTH_ERROR -> authErrorCounter.increment();
            case FORBIDDEN -> forbiddenCounter.increment();
            case CLIENT_ERROR -> clientErrorCounter.increment();
            case UNKNOWN -> unknownCounter.increment();
        }
    }
}
