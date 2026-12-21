package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCount;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCounts;
import de.tum.cit.aet.hephaestus.mentor.relationship.MentoringLog;
import de.tum.cit.aet.hephaestus.mentor.relationship.MentoringLogEvent;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.stereotype.Component;

/**
 * Starts the questions that people asked outside a workspace, at each tick of {@link MentorReviewRunner}. A person waits
 * for that answer, so the runner calls it every two seconds, also while the mentor takes up no reviews. The questions
 * have their own {@link #SLOTS}; only the model's call pool is shared with the reviews. Each run has its own virtual
 * thread: first the account's overdue questions end, then its next question is answered through
 * {@link PersonalQuestionHandler}. An account can have a second run on one replica, because the call of a question that
 * the person stopped can still be open. Across replicas, {@link MentorAttempts#claim} holds each account's limit. A
 * failed run counts as the step {@code question} and is logged by its class only. A failed listing counts and logs the
 * same way, but at most once per {@link MentorReviewRunner#REVIEW_EVERY}, as often as the review pass lists, so a short
 * database outage does not fire the pass's alert.
 */
@Component
@ConditionalOnAgentRuntime
@WorkspaceAgnostic("It iterates accounts, not workspaces: each account's questions run bound to that account alone")
class PersonalQuestionStarts {
    private static final MentoringLog LOG = MentoringLog.of(PersonalQuestionStarts.class);

    /** At most this many questions run at once on one replica, beside the review slots. */
    static final int SLOTS = 8;

    /** How long a claim holds an attempt before its first call ends. A crashed replica's question waits this long. */
    static final Duration LEASE = Duration.ofMinutes(3);

    private static final int OVERDUE = 20;

    private final MentorAttempts attempts;
    private final MentorAttemptRepository due;
    private final PersonalQuestionHandler handler;
    private final MentorCounts counts;

    /** The runs of each account on this replica; the map's lock guards it. */
    private final Map<Long, Integer> running = new HashMap<>();

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    /** When a failed listing last counted, by {@link System#nanoTime()}. Only the scheduler's thread lists. */
    private long listingFailed = System.nanoTime() - MentorReviewRunner.REVIEW_EVERY.toNanos();

    PersonalQuestionStarts(
            MentorAttempts attempts,
            MentorAttemptRepository due,
            PersonalQuestionHandler handler,
            MeterRegistry meters) {
        this.attempts = attempts;
        this.due = due;
        this.handler = handler;
        this.counts = new MentorCounts(meters);
    }

    /** Starts the next accounts' questions while a slot is free, and returns at once. */
    void start() {
        if (running() >= SLOTS) return;
        try {
            for (long account : due.questionsDue(SLOTS * 2)) {
                if (running() >= SLOTS) return;
                if (take(account)) threads.execute(() -> run(account));
            }
        } catch (RuntimeException failed) {
            long now = System.nanoTime();
            if (now - listingFailed < MentorReviewRunner.REVIEW_EVERY.toNanos()) return;
            listingFailed = now;
            counts.increment(MentorCount.QUESTION_RUN_FAILED);
            LOG.warn(MentoringLogEvent.QUESTIONS_LIST_FAILED, failed);
        }
    }

    /** Ends the account's overdue questions, then answers its next one, if any. */
    void answer(long account) {
        int ended = attempts.control(account, MentorRequest.Kind.MESSAGE, OVERDUE);
        for (int i = 0; i < ended; i++) counts.increment(MentorCount.PERSONAL_QUESTION_NOT_ANSWERED);
        for (var lease : attempts.claim(account, MentorRequest.Kind.MESSAGE, WorkClass.INTERACTIVE, 1, LEASE)) {
            var _ = handler.run(lease);
        }
    }

    @PreDestroy
    void stop() {
        threads.shutdownNow();
    }

    private void run(long account) {
        try {
            answer(account);
        } catch (RuntimeException failed) {
            counts.increment(MentorCount.QUESTION_RUN_FAILED);
            LOG.warn(MentoringLogEvent.QUESTION_RUN_FAILED, failed);
        } finally {
            free(account);
        }
    }

    private int running() {
        synchronized (running) {
            return running.values().stream().mapToInt(Integer::intValue).sum();
        }
    }

    private boolean take(long account) {
        synchronized (running) {
            if (running.getOrDefault(account, 0) >= MentorAttempts.OWNER_LEASES) return false;
            var _ = running.merge(account, 1, Integer::sum);
            return true;
        }
    }

    private void free(long account) {
        synchronized (running) {
            var _ = running.computeIfPresent(account, (id, runs) -> runs == 1 ? null : runs - 1);
        }
    }
}
