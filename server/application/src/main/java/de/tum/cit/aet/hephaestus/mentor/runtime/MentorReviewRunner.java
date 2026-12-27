package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCount;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCounts;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.io.Serial;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs each team's question before its review, with one virtual thread per team and at most four at a time. */
@Component
@ConditionalOnAgentRuntime
@WorkspaceAgnostic("Each team runs bound to its own workspace")
class MentorReviewRunner {
    private static final Logger log = LoggerFactory.getLogger(MentorReviewRunner.class);

    static final Duration LEASE = Duration.ofMinutes(10);
    static final int SLOTS = 4;
    private final MentorReviewProperties properties;
    private final MentorTeamAttempts teamAttempts;
    private final TeamReviewWork teamWork;
    private final TeamQuestionWork questionWork;
    private final MentorCounts counts;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final Set<ReviewScope.Team> running = ConcurrentHashMap.newKeySet();

    // Only the fixed-delay scheduler advances this position. A completed pass starts over on the next tick.
    private ReviewScope.@Nullable Team lastStarted;

    MentorReviewRunner(
            MentorReviewProperties properties,
            MeterRegistry meters,
            MentorTeamAttempts teamAttempts,
            TeamReviewWork teamWork,
            TeamQuestionWork questionWork) {
        this.properties = properties;
        this.teamAttempts = teamAttempts;
        this.teamWork = teamWork;
        this.questionWork = questionWork;
        this.counts = new MentorCounts(meters);
    }

    @Scheduled(fixedDelay = 15, initialDelay = 45, timeUnit = TimeUnit.SECONDS)
    public void tick() {
        if (properties.enabled()) teams();
    }

    /** The scheduler alone takes a slot. The team's thread gives it back after both claims. */
    private void teams() {
        ReviewScope.@Nullable Team after = lastStarted;
        List<ReviewScope.Team> page;
        do {
            try {
                page = teamAttempts.teams(after, MentorReviewPass.OWNERS_PER_PAGE);
            } catch (RuntimeException failed) {
                counts.increment(MentorCount.REVIEW_RUN_FAILED);
                log.warn("The mentor's review runner could not list the teams; the next tick tries again", failed);
                return;
            }
            for (var team : page) {
                if (running.size() >= SLOTS) return;
                if (!running.add(team)) continue;
                threads.execute(() -> {
                    try {
                        for (var lease : teamAttempts.claim(team, WorkClass.INTERACTIVE, 1, LEASE)) {
                            var _ = questionWork.run(lease);
                        }
                        for (var lease : teamAttempts.claim(team, WorkClass.BACKGROUND, 1, LEASE)) {
                            var _ = teamWork.run(lease);
                        }
                    } catch (TeamReviewEndings.Busy _) {
                        log.debug("A team's refused work found its rows held; the next tick tries it again");
                    } catch (RuntimeException failed) {
                        counts.increment(MentorCount.REVIEW_RUN_FAILED);
                        log.warn(
                                "The mentor's review or question attempt failed for one team; its lease lapses and a"
                                        + " later claim tries it again",
                                new TextlessFailure(failed));
                    } finally {
                        running.remove(team);
                    }
                });
                lastStarted = team;
            }
            if (!page.isEmpty()) after = page.getLast();
        } while (page.size() == MentorReviewPass.OWNERS_PER_PAGE);
        lastStarted = null;
    }

    @PreDestroy
    void stop() {
        threads.shutdownNow();
    }

    /**
     * A team's attempt failure with its class and stack only. The attempt sends the model call and
     * parses its reply, so the message or a cause can quote model, provider or Slack text, which no log may carry.
     */
    private static final class TextlessFailure extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        TextlessFailure(Throwable failed) {
            super(failed.getClass().getName(), null, false, true);
            setStackTrace(failed.getStackTrace());
        }
    }
}
