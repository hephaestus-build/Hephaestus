package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCount;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCounts;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCounts.Stage;
import de.tum.cit.aet.hephaestus.relationship.MentoringLog;
import de.tum.cit.aet.hephaestus.relationship.MentoringLogEvent;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The age of the oldest mentor review work that waits, as the gauge {@code mentor.review.waiting} by stage, from one
 * read each 30 seconds, never one read per scrape. A review whose seal chose the mentor closes at the seal and has no
 * feedback until its request answers, so this is the only signal that sees it stall. It runs whether or not the
 * mentor's review pass is on: a pass that is off is one of the causes that it reports.
 *
 * <p>The stage {@code event} is a sealed review that the intake has not opened. The stage {@code attempt} is a review
 * attempt that is due, queued and not claimed. A gauge is NaN before the first read. A read that fails keeps the last
 * value, so that it never clears a firing alert, and counts as {@code mentor.review.waiting.read.failed}.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("The oldest waiting review work is one instance-wide age; the definer function names no row")
class MentorReviewWaiting {
    private static final MentoringLog LOG = MentoringLog.of(MentorReviewWaiting.class);

    private final MentorReviewWaitingRepository rows;
    private final MentorCounts counts;

    MentorReviewWaiting(MentorReviewWaitingRepository rows, MentorCounts counts) {
        this.rows = rows;
        this.counts = counts;
    }

    @Scheduled(fixedDelay = 30, initialDelay = 10, timeUnit = TimeUnit.SECONDS)
    void sample() {
        try {
            var read = rows.oldestWaiting();
            double event = age(read, Stage.EVENT);
            double attempt = age(read, Stage.ATTEMPT);
            counts.waiting(Stage.EVENT, event);
            counts.waiting(Stage.ATTEMPT, attempt);
        } catch (RuntimeException failure) {
            counts.increment(MentorCount.REVIEW_WAITING_READ_FAILED);
            LOG.warn(MentoringLogEvent.REVIEW_WAITING_READ_FAILED, failure);
        }
    }

    private static double age(List<MentorReviewWaitingRepository.Waiting> read, Stage stage) {
        String name = stage.name().toLowerCase(Locale.ROOT);
        for (var waiting : read) {
            if (name.equals(waiting.getStage())) return waiting.getSeconds();
        }
        return Double.NaN;
    }
}
