package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.reviews.job.MeasuredStatus;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import org.jspecify.annotations.Nullable;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;

/**
 * Review jobs in a stored status, as a row read from the database has it. Production moves a job only through its
 * named transitions and the guarded updates of {@code ReviewJobRepository}; a test that needs a job at some status
 * states the row instead of replaying the run that led there.
 */
public final class ReviewJobFixtures {
    private ReviewJobFixtures() {}

    /** A report that an earlier release stored, for retention, erasure and settlement. */
    public static void storedReport(ReviewJob job, JsonNode report) {
        storedReport(job, report, null, null);
    }

    public static void storedReport(
            ReviewJob job, JsonNode report, @Nullable MeasuredStatus status, @Nullable String error) {
        ReflectionTestUtils.setField(job, "output", report);
        ReflectionTestUtils.setField(job, "measuredStatus", status);
        ReflectionTestUtils.setField(job, "measuredError", error);
    }

    /** A job that no longer waits for its first claim had one: its attempt is 0 unless the test sets another. */
    public static void withStatus(ReviewJob job, ReviewJobStatus status) {
        ReflectionTestUtils.setField(job, "status", status);
        if (status != ReviewJobStatus.QUEUED && job.getAttempt() < 0) ReflectionTestUtils.setField(job, "attempt", 0);
    }
}
