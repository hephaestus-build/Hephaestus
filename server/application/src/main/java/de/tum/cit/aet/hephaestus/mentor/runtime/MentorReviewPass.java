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
 * Takes up each team's sealed reviews and checks its review and question deadlines. The model calls run on
 * {@link MentorReviewRunner}'s schedule, so a slow call never delays intake or timeouts.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("Each team runs bound to its own workspace")
public class MentorReviewPass {
    private static final Logger log = LoggerFactory.getLogger(MentorReviewPass.class);

    static final int OWNERS_PER_PAGE = 100;
    static final int EVENTS_PER_TEAM = 20;

    private final MentorReviewProperties properties;
    private final MentorReviewIntakePass intake;
    private final MentorTeamAttempts teamAttempts;
    private final MeterRegistry meters;

    /** Each step that this pass counts reads 0 from start, so its alert has a series before the first failure. */
    @PostConstruct
    void registerFailures() {
        for (String step : List.of("intake", "team")) {
            var _ = meters.counter(MentorMetrics.REVIEW_PASS_FAILURES, "step", step);
        }
    }

    @Scheduled(fixedDelay = 15, initialDelay = 30, timeUnit = TimeUnit.SECONDS)
    public void run() {
        if (!properties.enabled()) return;
        teams();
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
                    var _ = intake.admit(team, EVENTS_PER_TEAM);
                } catch (RuntimeException failed) {
                    failed("intake");
                    log.warn("The mentor's review intake failed for one team; the next run tries it again", failed);
                }
                // A failed intake must not keep the team's overdue work from ending. A member's question that ran
                // out of time or claims ends too; it writes nothing in the thread.
                try {
                    var _ = teamAttempts.control(team, MentorRequest.Kind.REVIEW, EVENTS_PER_TEAM);
                    var _ = teamAttempts.control(team, MentorRequest.Kind.MESSAGE, EVENTS_PER_TEAM);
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
