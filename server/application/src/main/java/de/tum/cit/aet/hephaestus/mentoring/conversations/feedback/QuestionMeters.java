package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks.afterCommit;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionDeliveries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * How each question on the work ends, and how long a person waits for the first answer. The outbox counts what becomes
 * of an answer on its way. Both meters count once the transaction commits.
 */
@Component
@ConditionalOnServerRole
public class QuestionMeters {
    /** How the session ended a question. Only {@link #REFUSED} has a reason. */
    public enum Outcome {
        /** The answer is in the outbox. */
        ANSWERED,
        /** The model decided to say nothing. */
        SILENT,
        /** The question is gone, or nobody may read or answer it there any more. */
        WITHDRAWN,
        /** A person or an admin stopped the answer. */
        STOPPED,
        /** A review looks at what the person objected to. */
        REVIEW,
        /** The server refused the last answer of the session. */
        REFUSED,
        /** The tool gave no answer for so long that nobody could read the question. */
        UNREAD,
        /** The model or the server failed for good. */
        FAILED
    }

    private static final String REPLY = "reply:";
    private static final String NO_REASON = "none";
    /** The server refused the call itself, so there is no reason of {@link Answer}. */
    private static final String OTHER = "other";

    /** The objective's 10 minutes, with room to see how far an answer missed it. */
    private static final Duration[] BOUNDS = {
        Duration.ofSeconds(30),
        Duration.ofMinutes(1),
        Duration.ofMinutes(2),
        Duration.ofMinutes(5),
        Duration.ofMinutes(10),
        Duration.ofMinutes(20),
        Duration.ofMinutes(30),
        Duration.ofHours(1),
        Duration.ofHours(4),
        Duration.ofHours(24)
    };

    private final MeterRegistry registry;
    private final SessionDeliveries deliveries;
    private final Clock clock;
    private final Timer firstAnswer;

    /** Registers every series at zero, because {@code increase()} misses a series that starts with a count. */
    QuestionMeters(MeterRegistry registry, SessionDeliveries deliveries, Clock clock) {
        this.registry = registry;
        this.deliveries = deliveries;
        this.clock = clock;
        for (var outcome : Outcome.values()) if (outcome != Outcome.REFUSED) counter(outcome, NO_REASON);
        for (var reason : Answer.Reason.values()) counter(Outcome.REFUSED, label(reason));
        counter(Outcome.REFUSED, OTHER);
        this.firstAnswer = Timer.builder(FeedbackMetrics.QUESTION_FIRST_ANSWER)
                .description("From the arrival of a question on the work to its first posted answer")
                .serviceLevelObjectives(BOUNDS)
                .register(registry);
    }

    /** @param reason as the session names it, only for {@link Outcome#REFUSED} */
    public void ended(Outcome outcome, @Nullable String reason) {
        afterCommit(counter(outcome, outcome == Outcome.REFUSED ? known(reason) : NO_REASON)::increment);
    }

    /** Call it where the outbox confirms an answer. Another text, or a corrected answer, counts nothing. */
    void sent(long workspace, long item, String key) {
        if (!key.startsWith(REPLY)) return;
        deliveries
                .askedAt(workspace, item, UUID.fromString(key.substring(REPLY.length())))
                .ifPresent(asked -> {
                    Duration waited = between(asked, clock.instant());
                    afterCommit(() -> firstAnswer.record(waited));
                });
    }

    static Duration between(Instant from, Instant to) {
        return to.isBefore(from) ? Duration.ZERO : Duration.between(from, to);
    }

    /** The session writes a reason in camel case. A label is one of a closed set, whatever arrives. */
    private static String known(@Nullable String reason) {
        return Arrays.stream(Answer.Reason.values())
                .filter(known -> known.name().replace("_", "").equalsIgnoreCase(reason))
                .findFirst()
                .map(QuestionMeters::label)
                .orElse(OTHER);
    }

    private Counter counter(Outcome outcome, String reason) {
        return Counter.builder(FeedbackMetrics.QUESTION_ENDED)
                .description("Questions on the work, by how the session ended them")
                .tag("outcome", label(outcome))
                .tag("reason", reason)
                .register(registry);
    }

    private static String label(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
