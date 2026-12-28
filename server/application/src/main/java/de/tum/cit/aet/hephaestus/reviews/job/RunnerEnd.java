package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** The failure of the workflow that spent the last retry. */
final class RunnerEnd {
    /** The capture key of a review program's crash in a running attempt. */
    static final String WORKFLOW_FAILURE_KEY = "workflowFailure";

    private RunnerEnd() {}

    static String workflowFailure(int attempt, int spent, @Nullable String answer) {
        var diagnosis = JsonNodeFactory.instance
                .objectNode()
                .put("attempt", attempt)
                .put("spent", spent)
                .put("failure", "WORKFLOW_FAILED");
        if (answer != null && !answer.isBlank()) diagnosis.put("message", CredentialForm.mask(answer));
        return diagnosis.toString();
    }

    /** The queued job's failure message, with its last attempt's crash when one was recorded. */
    static String retriesExhausted(ReviewJob job, int spentAttempts) {
        String why = describeWorkflowFailure(job.getCapture(), spentAttempts - 1);
        return why == null ? ReviewRunKind.RETRIES_EXHAUSTED : ReviewRunKind.RETRIES_EXHAUSTED + " " + why;
    }

    /**
     * Why the attempts ended, for a job whose retries ran out; null when the review programs of the attempt that spent
     * the last retry did not record a crash. The record names the retries spent before its attempt ({@code spent}), not
     * the lease epoch: a claim that waits raises the epoch, but runs no attempt and spends no retry.
     */
    private static @Nullable String describeWorkflowFailure(@Nullable JsonNode capture, int spentBeforeLastAttempt) {
        JsonNode record = capture == null ? null : capture.get(WORKFLOW_FAILURE_KEY);
        if (record == null || record.path("spent").asInt(-1) != spentBeforeLastAttempt) return null;
        return "WORKFLOW_FAILED".equals(record.path("failure").asString(""))
                ? "The workflow failed in the last attempt."
                : null;
    }
}
