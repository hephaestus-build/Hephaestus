package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import java.util.List;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the mentor's review work on its own thread while {@link MentorReviewProperties#enabled()} is set: for each
 * account and then each project team with review work, the intake of its sealed reviews, then the control pass over its
 * review requests, and for a team over its members' questions too; then the intake and control pass of each work place
 * with a sealed review (ADR 0160). All are database only and skip a row that another transaction holds, so every
 * replica can run them at once. The review attempts, which call a model, run on their own schedule
 * ({@link MentorReviewRunner}), so a slow call never delays this pass. A step that fails for an owner is counted
 * ({@link MentorMetrics#REVIEW_PASS_FAILURES}) and passed over until the next run, and the account's other step still
 * runs. Each review request that the control pass ends counts as {@code NOT_RUN} in
 * {@link MentorMetrics#REVIEW_OUTCOME}; the runner counts the ones it settles.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic(
        "It iterates accounts, teams and work places, not workspaces: each owner's work runs bound to that owner alone")
public class MentorReviewPass {
    private static final Logger log = LoggerFactory.getLogger(MentorReviewPass.class);

    static final int OWNERS_PER_PAGE = 100;
    static final int EVENTS_PER_ACCOUNT = 20;

    private final MentorReviewProperties properties;
    private final MentorReviewIntakePass intake;
    private final MentorAttempts attempts;
    private final MentorTeamAttempts teamAttempts;
    private final MentorWorkPlaceAttempts placeAttempts;
    private final MeterRegistry meters;

    /** Each step that this pass counts reads 0 from start, so its alert has a series before the first failure. */
    @PostConstruct
    void registerFailures() {
        for (String step : List.of("intake", "timeouts", "team")) {
            var _ = meters.counter(MentorMetrics.REVIEW_PASS_FAILURES, "step", step);
        }
    }

    @Scheduled(fixedDelay = 15, initialDelay = 30, timeUnit = TimeUnit.SECONDS)
    public void run() {
        if (!properties.enabled()) return;
        accounts();
        teams();
        workPlaces();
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
                    int ended = attempts.control(account, MentorRequest.Kind.REVIEW, EVENTS_PER_ACCOUNT);
                    if (ended > 0)
                        meters.counter(MentorMetrics.REVIEW_OUTCOME, "outcome", ReviewOutcome.NOT_RUN.name())
                                .increment(ended);
                } catch (RuntimeException failed) {
                    failed("timeouts");
                    log.warn(
                            "The mentor's review timeouts failed for one account; the next run tries it again", failed);
                }
            }
            if (!page.isEmpty()) after = page.getLast();
        } while (page.size() == OWNERS_PER_PAGE);
    }

    private void failed(String step) {
        meters.counter(MentorMetrics.REVIEW_PASS_FAILURES, "step", step).increment();
    }

    /** Each work place's intake, then its control pass; a failure of one leaves the other to run. */
    private void workPlaces() {
        ReviewScope.@Nullable WorkPlace after = null;
        List<ReviewScope.WorkPlace> page;
        do {
            page = placeAttempts.places(after, OWNERS_PER_PAGE);
            for (var place : page) {
                try {
                    var _ = placeAttempts.admit(place, EVENTS_PER_ACCOUNT);
                } catch (RuntimeException failed) {
                    failed("intake");
                    log.warn(
                            "The mentor's review intake failed for one work place; the next run tries it again",
                            failed);
                }
                try {
                    int ended = placeAttempts.control(place, EVENTS_PER_ACCOUNT);
                    if (ended > 0)
                        meters.counter(MentorMetrics.REVIEW_OUTCOME, "outcome", ReviewOutcome.NOT_RUN.name())
                                .increment(ended);
                } catch (RuntimeException failed) {
                    failed("timeouts");
                    log.warn(
                            "The mentor's review timeouts failed for one work place; the next run tries it again",
                            failed);
                }
            }
            if (!page.isEmpty()) after = page.getLast();
        } while (page.size() == OWNERS_PER_PAGE);
    }

    private void teams() {
        ReviewScope.@Nullable Team after = null;
        List<ReviewScope.Team> page;
        do {
            page = teamAttempts.teams(after, OWNERS_PER_PAGE);
            for (var team : page) {
                try {
                    var _ = intake.admit(team, EVENTS_PER_ACCOUNT);
                } catch (RuntimeException failed) {
                    failed("intake");
                    log.warn("The mentor's review intake failed for one team; the next run tries it again", failed);
                }
                // A failed intake must not keep the team's overdue work from ending. A member's question that ran
                // out of time or claims ends too; it writes nothing in the thread.
                try {
                    var _ = teamAttempts.control(team, MentorRequest.Kind.REVIEW, EVENTS_PER_ACCOUNT);
                    var _ = teamAttempts.control(team, MentorRequest.Kind.MESSAGE, EVENTS_PER_ACCOUNT);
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
