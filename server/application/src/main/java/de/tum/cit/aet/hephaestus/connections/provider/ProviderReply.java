package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.platform.errors.TransientFailure;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.ResponseError;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.FieldAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.modulith.NamedInterface;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.Exceptions;

/**
 * What one provider response means for the work that asked: the one classification of every provider's status, headers,
 * body errors and quota. A caller decides by the class, never by a status code. A throttle is a wait until the
 * provider's own deadline, never a miss: GitHub and GitLab name it by status, by header, or only in the body.
 */
@NamedInterface(name = "provider", propagate = false)
public sealed interface ProviderReply {
    /** The provider answered. Errors under one aliased field, if any, leave only those fields unanswered. */
    @NamedInterface(name = "provider", propagate = false)
    record Ok() implements ProviderReply {}

    /** The provider says that the read resource does not exist. */
    @NamedInterface(name = "provider", propagate = false)
    record NotFound() implements ProviderReply {}

    /** The provider limits further reads with this credential until {@code until}. */
    @NamedInterface(name = "provider", propagate = false)
    record Throttled(Instant until) implements ProviderReply {
        /** Whole seconds, rounded up, so nobody comes back too early. */
        public long waitSeconds(Instant now) {
            Duration wait = Duration.between(now, until);
            return wait.toSeconds() + (wait.toNanosPart() > 0 ? 1 : 0);
        }

        /** The wait as the end of the sentence "Try again …". It is rounded up. */
        public String waitInWords(Instant now) {
            long minutes = Math.ceilDiv(waitSeconds(now), 60);
            if (minutes == 1) return "in 1 minute";
            if (minutes <= 60) return "in " + minutes + " minutes";
            long hours = Math.ceilDiv(minutes, 60);
            return hours <= 24 ? "in " + hours + " hours" : "later";
        }
    }

    /** The provider refuses the credential itself. This says nothing about the resource that the call names. */
    @NamedInterface(name = "provider", propagate = false)
    record AuthLost() implements ProviderReply {}

    /** The provider accepts the credential and refuses this one read. This says nothing about the credential. */
    @NamedInterface(name = "provider", propagate = false)
    record Forbidden() implements ProviderReply {}

    /** Any other failure. {@code reason} names its kind only, never provider text. */
    @NamedInterface(name = "provider", propagate = false)
    record Failed(FailureKind kind, String reason) implements ProviderReply {
        public Failed(String reason) {
            this(FailureKind.UNKNOWN, reason);
        }
    }

    @NamedInterface(name = "provider", propagate = false)
    enum FailureKind {
        CLIENT,
        SERVER,
        TIMEOUT,
        RESOURCE_LIMIT,
        UNKNOWN,
    }

    /** Carries an observed deadline through a failed or deferred transport read. */
    @NamedInterface(name = "provider", propagate = false)
    final class ThrottleException extends RuntimeException implements TransientFailure {
        private static final long serialVersionUID = 1L;

        private final Instant until;

        public ThrottleException(Instant until) {
            super("Provider throttled until " + until);
            this.until = until;
        }

        public Instant until() {
            return until;
        }
    }

    /**
     * What the transport saw of one response, so an answered request is classified with its headers too.
     *
     * @param headers names in lower case, first value each
     */
    @NamedInterface(name = "provider", propagate = false)
    record Exchange(int status, Map<String, String> headers) {
        public Exchange {
            headers = Map.copyOf(headers);
        }
    }

    /**
     * The provider's HTTP refusal behind a failed read, or null. The GraphQL client wraps it in its transport exception,
     * so the classification looks through the causes.
     */
    static @Nullable WebClientResponseException refusalOf(Throwable failure) {
        return causeOf(failure, WebClientResponseException.class);
    }

    static <T extends Throwable> @Nullable T causeOf(Throwable failure, Class<T> type) {
        return causeOf(failure, type, 16);
    }

    private static <T extends Throwable> @Nullable T causeOf(Throwable failure, Class<T> type, int remaining) {
        // Bound each path because causes can loop and Reactor can nest joined failures.
        if (remaining == 0) return null;
        if (type.isInstance(failure)) return type.cast(failure);
        if (Exceptions.isMultiple(failure)) {
            for (Throwable member : Exceptions.unwrapMultiple(failure)) {
                T match = causeOf(member, type, remaining - 1);
                if (match != null) return match;
            }
        }
        Throwable cause = failure.getCause();
        return cause == null ? null : causeOf(cause, type, remaining - 1);
    }

    /** An HTTP 403 can name a throttle only in its error body, with no GraphQL envelope. */
    static Signal signalOf(WebClientResponseException refusal) {
        int status = refusal.getStatusCode().value();
        List<BodyError> errors =
                status == 403 ? List.of(new BodyError(null, refusal.getResponseBodyAsString(), false)) : List.of();
        return new Signal(status, headersOf(refusal.getHeaders()), errors, null, null);
    }

    static Signal signalOf(FieldAccessException failure) {
        List<ResponseError> fieldErrors = failure.getField().getErrors();
        return graphQlSignal(
                failure.getResponse(), null, error -> !fieldErrors.isEmpty() && !fieldErrors.contains(error));
    }

    /** Reads the HTTP exchange and the GraphQL envelope while leaving the original data and paths available. */
    static Signal graphQlSignal(
            ClientGraphQlResponse response, @Nullable Exchange exchange, Predicate<ResponseError> underAlias) {
        List<BodyError> errors = new ArrayList<>();
        List<ResponseError> responseErrors = response.getErrors();
        for (int index = 0; index < responseErrors.size(); index++) {
            ResponseError error = responseErrors.get(index);
            errors.add(new BodyError(errorType(response, index), error.getMessage(), underAlias.test(error)));
        }
        var field = response.isValid() ? response.field("rateLimit") : null;
        Integer remaining = null;
        Instant resetAt = null;
        if (field != null && field.getValue() instanceof Map<?, ?> quota) {
            if (quota.get("remaining") instanceof Number left) remaining = left.intValue();
            if (quota.get("resetAt") instanceof String reset) {
                try {
                    resetAt = Instant.parse(reset);
                } catch (DateTimeParseException ignored) {
                    // No usable reset in the body.
                }
            }
        }
        int status = exchange == null ? 200 : exchange.status();
        return new Signal(status, exchange == null ? Map.of() : exchange.headers(), errors, remaining, resetAt);
    }

    /** GitHub can put its type alongside the message. GitLab can put it in extensions.code. */
    static @Nullable String errorType(ClientGraphQlResponse response, int index) {
        Map<String, Object> extensions = response.getErrors().get(index).getExtensions();
        if (extensions != null) {
            if (extensions.get("type") instanceof String type) return type.toUpperCase(Locale.ROOT);
            if (extensions.get("code") instanceof String code) return code.toUpperCase(Locale.ROOT);
        }
        if (response.toMap().get("errors") instanceof List<?> errors
                && index < errors.size()
                && errors.get(index) instanceof Map<?, ?> error
                && error.get("type") instanceof String type) {
            return type.toUpperCase(Locale.ROOT);
        }
        return null;
    }

    /** The first value of each header, by its name in lower case, as a {@link Signal} holds them. */
    static Map<String, String> headersOf(HttpHeaders headers) {
        Map<String, String> lower = new HashMap<>();
        headers.forEach((name, values) -> {
            if (!values.isEmpty()) lower.putIfAbsent(name.toLowerCase(Locale.ROOT), values.getFirst());
        });
        return lower;
    }

    /** The wait for a throttle that names no deadline: GitHub asks for at least a minute after a secondary limit. */
    Duration UNNAMED_WAIT = Duration.ofMinutes(1);

    /**
     * One response as the transport and the body show it.
     *
     * @param status the HTTP status
     * @param headers the response headers, names in lower case, first value each
     * @param errors the body's GraphQL errors, empty for none
     * @param remaining the quota that the body reports left, or null
     * @param resetAt when the body says the quota resets, or null
     */
    @NamedInterface(name = "provider", propagate = false)
    record Signal(
            int status,
            Map<String, String> headers,
            List<BodyError> errors,
            @Nullable Integer remaining,
            @Nullable Instant resetAt) {
        public Signal {
            headers = Map.copyOf(headers);
            errors = List.copyOf(errors);
        }

        public String summary(ProviderReply reply) {
            if (reply instanceof Failed failed) return failed.reason();
            if (status / 100 != 2) return "HTTP " + status;
            if (reply instanceof Throttled) return "GraphQL rate limit";
            return errors.stream()
                    .filter(error -> !error.underAlias())
                    .findFirst()
                    .map(error -> "GraphQL " + error.type())
                    .orElse("No provider error");
        }
    }

    /**
     * One GraphQL error of a body.
     *
     * @param underAlias whether its path names one aliased field, which spoils only that field
     */
    record BodyError(@Nullable String type, @Nullable String message, boolean underAlias) {}

    static ProviderReply classify(Signal signal, Instant now) {
        Integer remainingHeader = integer(first(signal.headers(), "x-ratelimit-remaining", "ratelimit-remaining"));
        Instant resetHeader = epoch(first(signal.headers(), "x-ratelimit-reset", "ratelimit-reset"));
        boolean primaryQuotaAvailable =
                signal.headers().containsKey("x-ratelimit-reset") && remainingHeader != null && remainingHeader > 0;
        Instant retryAfter = retryAfter(signal.headers().get("retry-after"), now);
        boolean exhausted = (remainingHeader != null && remainingHeader <= 0)
                || (signal.remaining() != null && signal.remaining() <= 0);
        boolean throttleInBody = signal.errors().stream().anyMatch(ProviderReply::isThrottle);
        int status = signal.status();
        boolean throttled = status == 429
                || throttleInBody
                || (status == 403 && (retryAfter != null || exhausted))
                || (status / 100 == 2 && !signal.errors().isEmpty() && (exhausted || retryAfter != null));
        if (throttled) {
            List<Instant> deadlines = new ArrayList<>();
            if (retryAfter != null) deadlines.add(retryAfter);
            // The quota's reset applies when the quota is spent. A secondary limit leaves it, so its reset can be an
            // hour away from the real wait.
            if (exhausted || (status == 429 && !primaryQuotaAvailable)) {
                Instant reset = resetHeader != null ? resetHeader : signal.resetAt();
                if (reset != null) deadlines.add(reset);
            }
            Instant until = deadlines.stream().max(Instant::compareTo).orElse(now.plus(UNNAMED_WAIT));
            return new Throttled(until.isAfter(now) ? until : now.plus(UNNAMED_WAIT));
        }
        if (status == 401) return new AuthLost();
        if (status == 403) return new Forbidden();
        if (status == 404) return new NotFound();
        // The provider or a proxy stopped waiting for the request, so this does not say that the provider refused it.
        if (status == 408) return new Failed(FailureKind.TIMEOUT, "HTTP 408");
        if (status / 100 != 2) {
            return new Failed(
                    switch (status / 100) {
                        case 4 -> FailureKind.CLIENT;
                        case 5 -> FailureKind.SERVER;
                        default -> FailureKind.UNKNOWN;
                    },
                    "HTTP " + status);
        }
        for (BodyError error : signal.errors()) {
            if (error.underAlias()) continue;
            String type = error.type() == null ? "" : error.type();
            return switch (type) {
                case "NOT_FOUND" -> new NotFound();
                case "UNAUTHENTICATED" -> new AuthLost();
                // GitLab says UNAUTHORIZED to a good token that may not read one resource.
                case "UNAUTHORIZED", "FORBIDDEN" -> new Forbidden();
                case "MAX_NODE_LIMIT_EXCEEDED", "RESOURCE_LIMITS_EXCEEDED", "MAX_COMPLEXITY_EXCEEDED" ->
                    new Failed(FailureKind.RESOURCE_LIMIT, "GraphQL resource limit: " + type);
                case "INTERNAL_ERROR", "SERVICE_UNAVAILABLE" -> new Failed(FailureKind.SERVER, "GraphQL " + type);
                default -> classifyGraphQlFailure(error, signal.errors().size());
            };
        }
        return new Ok();
    }

    /**
     * Whether an answer that {@link #classify} calls a limit says that the provider did nothing. A successful status
     * with an error and a spent count is a limit too. That is right for a read, which can come again, but a write can
     * spend the last call and fail for another reason.
     */
    static boolean refusedForItsLimit(Signal limited) {
        return limited.status() / 100 != 2
                || limited.headers().containsKey("retry-after")
                || limited.errors().stream().anyMatch(ProviderReply::isThrottle);
    }

    private static Failed classifyGraphQlFailure(BodyError error, int count) {
        String text = lowerMessage(error);
        if (text.contains("couldn't respond in time")
                || text.contains("could not respond in time")
                || text.contains("something went wrong while executing")
                || text.contains("timedout")
                || text.contains("timed out")) {
            return new Failed(FailureKind.TIMEOUT, "GraphQL timeout");
        }
        String type = error.type() != null && error.type().matches("[A-Z_]{1,64}") ? error.type() : "other";
        return new Failed("Unclassified GraphQL error: type=" + type + ", errors=" + count);
    }

    /** A rate limit, a secondary limit or GitHub's abuse detection, by its type or by its text. */
    private static boolean isThrottle(BodyError error) {
        if ("RATE_LIMIT".equals(error.type())
                || "RATE_LIMITED".equals(error.type())
                || "TOO_MANY_REQUESTS".equals(error.type())) return true;
        if ("NOT_FOUND".equals(error.type())) return false;
        String text = lowerMessage(error);
        return text.contains("rate limit")
                || text.contains("ratelimit")
                || text.contains("secondary rate")
                || text.contains("abuse detection")
                || text.contains("throttled")
                // GitLab's answer to a note that comes too soon after the others.
                || text.contains("requested too many times");
    }

    private static String lowerMessage(BodyError error) {
        return error.message() == null ? "" : error.message().toLowerCase(Locale.ROOT);
    }

    private static @Nullable String first(Map<String, String> headers, String... names) {
        for (String name : names) {
            String value = headers.get(name);
            if (value != null) return value;
        }
        return null;
    }

    private static @Nullable Integer integer(@Nullable String value) {
        try {
            return value == null ? null : Integer.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static @Nullable Long seconds(@Nullable String value) {
        try {
            return value == null ? null : Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static @Nullable Instant epoch(@Nullable String value) {
        Long seconds = seconds(value);
        if (seconds == null || seconds < Instant.MIN.getEpochSecond()) return null;
        return Instant.ofEpochSecond(Math.min(seconds, Instant.MAX.getEpochSecond()));
    }

    private static @Nullable Instant retryAfter(@Nullable String value, Instant now) {
        if (value == null) return null;
        String header = value.trim();
        // Outline sends fractions of a second. A wait that ends too early earns another refusal, so round up.
        if (header.matches("[0-9]+(\\.[0-9]+)?")) {
            int point = header.indexOf('.');
            Long seconds = seconds(point < 0 ? header : header.substring(0, point));
            long available = Instant.MAX.getEpochSecond() - now.getEpochSecond();
            if (seconds == null || seconds >= available) return Instant.MAX;
            boolean fraction = point >= 0 && header.substring(point).matches(".*[1-9].*");
            return now.plusSeconds(fraction ? seconds + 1 : seconds);
        }
        try {
            return DateTimeFormatter.RFC_1123_DATE_TIME.parse(header, Instant::from);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
