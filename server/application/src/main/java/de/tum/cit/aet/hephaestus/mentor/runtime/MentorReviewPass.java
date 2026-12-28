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
 * Takes up each board's sealed reviews and checks its review deadlines. The model calls run on
 * {@link MentorReviewRunner}'s schedule, so a slow call never delays intake or timeouts.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("Each board runs bound to its own workspace")
public class MentorReviewPass {
    private static final Logger log = LoggerFactory.getLogger(MentorReviewPass.class);

    static final int OWNERS_PER_PAGE = 100;
    static final int EVENTS_PER_BOARD = 20;

    private final MentorReviewProperties properties;
    private final MentorReviewIntakePass intake;
    private final MentorBoardAttempts boardAttempts;
    private final MeterRegistry meters;

    /** Each step that this pass counts reads 0 from start, so its alert has a series before the first failure. */
    @PostConstruct
    void registerFailures() {
        for (String step : List.of("intake", "board")) {
            var _ = meters.counter(MentorMetrics.REVIEW_PASS_FAILURES, "step", step);
        }
    }

    @Scheduled(fixedDelay = 15, initialDelay = 30, timeUnit = TimeUnit.SECONDS)
    public void run() {
        if (!properties.enabled()) return;
        boards();
    }

    private void failed(String step) {
        meters.counter(MentorMetrics.REVIEW_PASS_FAILURES, "step", step).increment();
    }

    private void boards() {
        ReviewScope.@Nullable Board after = null;
        List<ReviewScope.Board> page;
        do {
            page = boardAttempts.boards(after, OWNERS_PER_PAGE);
            for (var board : page) {
                try {
                    var _ = intake.admit(board, EVENTS_PER_BOARD);
                } catch (RuntimeException failed) {
                    failed("intake");
                    log.warn("The mentor's review intake failed for one board; the next run tries it again", failed);
                }
                // A failed intake must not keep the board's overdue work from ending.
                try {
                    var _ = boardAttempts.control(board, MentorRequest.Kind.REVIEW, EVENTS_PER_BOARD);
                } catch (BoardReviewEndings.Busy _) {
                    log.debug("A board's review ending found its rows held; the next run tries it again");
                } catch (RuntimeException failed) {
                    failed("board");
                    log.warn("The mentor's review pass failed for one board; the next run tries it again", failed);
                }
            }
            if (!page.isEmpty()) after = page.getLast();
        } while (page.size() == OWNERS_PER_PAGE);
    }
}
