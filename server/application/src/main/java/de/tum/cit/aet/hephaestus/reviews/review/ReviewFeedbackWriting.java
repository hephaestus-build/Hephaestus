package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackWriting;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.EnumMap;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

/** Records the feedback outcome while the caller holds the review. */
@Component
@ConditionalOnServerRole
@NamedInterface(name = "review", propagate = false)
public class ReviewFeedbackWriting {
    private static final Logger log = LoggerFactory.getLogger(ReviewFeedbackWriting.class);
    public static final String WORK_FAILED = "workFeedbackFailed";
    private static final String MODEL_UNAVAILABLE = "feedbackModelUnavailable";
    private final EnumMap<Failure, Counter> failed = new EnumMap<>(Failure.class);
    private final Clock clock;

    @NamedInterface(name = "review", propagate = false)
    public enum Failure {
        WORKFLOW_FAILED(0),
        TIME(1),
        LIMIT(2);

        private final int priority;

        Failure(int priority) {
            this.priority = priority;
        }

        public boolean outranks(@Nullable Failure other) {
            return other == null || priority > other.priority;
        }

        public static Failure of(String reason) {
            return switch (reason) {
                case "TIME" -> TIME;
                case "LIMIT" -> LIMIT;
                default -> WORKFLOW_FAILED;
            };
        }
    }

    public ReviewFeedbackWriting(MeterRegistry meters, Clock clock) {
        for (var reason : Failure.values())
            failed.put(reason, meters.counter(PracticeMetrics.REVIEW_FEEDBACK_FAILED, "reason", reason.name()));
        this.clock = clock;
    }

    public static boolean isOpen(Review review) {
        return review.getFeedbackWriting() == null
                && review.getKind() == ReviewKind.ITEM
                && review.getOrigin() != ReviewOrigin.BACKFILL
                && !new ItemKind(review.getItemKind()).isCapturedWork();
    }

    public void record(Review review, FeedbackWriting outcome, boolean workAnswered) {
        record(
                review,
                outcome,
                workAnswered,
                false,
                outcome == FeedbackWriting.FAILED ? Failure.WORKFLOW_FAILED : null);
    }

    public void record(
            Review review,
            FeedbackWriting outcome,
            boolean workAnswered,
            boolean workFailed,
            @Nullable Failure reason) {
        if (!isOpen(review)) return;
        if (workAnswered && review.getWorkFeedbackAt() == null) review.setWorkFeedbackAt(clock.instant());
        review.setFeedbackWriting(outcome);
        if (workFailed) {
            var checks = (ObjectNode) review.getChecks().deepCopy();
            checks.put(WORK_FAILED, true);
            review.setChecks(checks);
        }
        if (reason != null)
            TransactionCallbacks.afterCommit(() -> {
                Objects.requireNonNull(failed.get(reason)).increment();
                log.atInfo()
                        .addKeyValue("review.id", review.getId())
                        .addKeyValue("reason", reason)
                        .log("Feedback writing failed");
            });
    }

    /** Ends feedback when the review can keep its observations but its frozen model cannot write. */
    public void modelUnavailable(Review review) {
        if (!isOpen(review)) return;
        var checks = (ObjectNode) review.getChecks().deepCopy();
        checks.put(MODEL_UNAVAILABLE, true);
        review.setChecks(checks);
        review.setFeedbackWriting(FeedbackWriting.NOTHING_TO_SAY);
    }

    static boolean hasUnavailableModel(Review review) {
        return review.getChecks().path(MODEL_UNAVAILABLE).asBoolean(false);
    }
}
