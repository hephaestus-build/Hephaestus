package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the mentor's review work on its own thread while {@link MentorReviewProperties#enabled()} is set: for each
 * account with review work, the intake of its sealed reviews, the control pass over its review requests, then its next
 * due review attempt; then the control pass of each project team with mentor work. Intake and control are database
 * only. The review attempt calls a model, so it runs only with the agent runtime ({@link MentorReviewRunner}). Each
 * step skips a row that another transaction holds, so every replica can run them at once. A step that fails for an
 * owner is counted ({@link MentorMetrics#REVIEW_PASS_FAILURES}) and passed over until the next run, and the account's
 * other steps still run.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("It iterates accounts and teams, not workspaces: each owner's work runs bound to that owner alone")
public class MentorReviewPass {
    private static final Logger log = LoggerFactory.getLogger(MentorReviewPass.class);

    static final int OWNERS_PER_PAGE = 100;
    static final int EVENTS_PER_ACCOUNT = 20;

    private final MentorReviewProperties properties;
    private final MentorReviewIntakePass intake;
    private final MentorAttempts attempts;
    private final MentorTeamAttempts teamAttempts;
    private final ObjectProvider<MentorReviewRunner> runner;
    private final MeterRegistry meters;

    @Scheduled(fixedDelay = 15, initialDelay = 30, timeUnit = TimeUnit.SECONDS)
    public void run() {
        if (!properties.enabled()) return;
        accounts();
        teams();
    }

    private void accounts() {
        long after = Long.MIN_VALUE;
        List<Long> page;
        do {
            page = intake.owners(after, OWNERS_PER_PAGE);
            for (long account : page) {
                try {
                    var _ = intake.admit(account, EVENTS_PER_ACCOUNT);
                } catch (RuntimeException failed) {
                    failed("intake");
                    log.warn("The mentor's review intake failed for one account; the next run tries it again", failed);
                }
                // A failed intake must not keep the account's overdue work from ending.
                try {
                    var _ = attempts.control(account, MentorRequest.Kind.REVIEW, EVENTS_PER_ACCOUNT);
                } catch (RuntimeException failed) {
                    failed("timeouts");
                    log.warn(
                            "The mentor's review timeouts failed for one account; the next run tries it again", failed);
                }
                @Nullable MentorReviewRunner reviews = runner.getIfAvailable();
                if (reviews != null) {
                    try {
                        var _ = reviews.run(account);
                    } catch (RuntimeException failed) {
                        failed("run");
                        log.warn(
                                "The mentor's review attempt failed for one account; its lease lapses and a later"
                                        + " claim tries it again",
                                failed);
                    }
                }
            }
            if (!page.isEmpty()) after = page.getLast();
        } while (page.size() == OWNERS_PER_PAGE);
    }

    private void failed(String step) {
        meters.counter(MentorMetrics.REVIEW_PASS_FAILURES, "step", step).increment();
    }

    private void teams() {
        ReviewScope.@Nullable Team after = null;
        List<ReviewScope.Team> page;
        do {
            page = teamAttempts.teams(after, OWNERS_PER_PAGE);
            for (var team : page) {
                try {
                    var _ = teamAttempts.control(team, MentorRequest.Kind.REVIEW, EVENTS_PER_ACCOUNT);
                } catch (TeamReviewEndings.Busy _) {
                    log.debug("A team's review ending found its rows held; the next run tries it again");
                } catch (RuntimeException failed) {
                    failed("team");
                    log.warn("The mentor's review pass failed for one team; the next run tries it again", failed);
                }
            }
            if (!page.isEmpty()) after = page.getLast();
        } while (page.size() == OWNERS_PER_PAGE);
    }
}
