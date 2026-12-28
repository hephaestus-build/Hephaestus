package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Keeps on a running attempt the error this server answered its results with: which request failed and the cause
 * classified by type, never the exception's message. The attempt's terminal error names it, as the sandbox's log is not
 * collected. The write is fenced on the attempt's run, so a stale attempt writes nothing.
 */
@Component
@ConditionalOnAgentRuntime
@NamedInterface(name = "jobs", propagate = false)
public class AttemptServerErrors {
    /** The capture key of the server's own error while it answered a running attempt. */
    static final String SERVER_ERROR_KEY = "serverError";

    private static final Logger log = LoggerFactory.getLogger(AttemptServerErrors.class);

    /** A request of the review sandbox that this server answers. */
    @NamedInterface(name = "jobs", propagate = false)
    public enum Request {
        SAVE("saved a result"),
        ADMIT("admitted the results");

        private final String phrase;

        Request(String phrase) {
            this.phrase = phrase;
        }
    }

    private final Counter errors;
    private final ReviewJobRepository jobs;
    private final ObjectMapper mapper;
    private final TransactionTemplate transactions;

    AttemptServerErrors(
            ReviewJobRepository jobs,
            ObjectMapper mapper,
            PlatformTransactionManager transactions,
            MeterRegistry registry) {
        errors = registry.counter(PracticeMetrics.AGENT_JOB_SERVER_ERROR);
        this.jobs = jobs;
        this.mapper = mapper;
        this.transactions = new TransactionTemplate(transactions);
    }

    /** Best effort: the answer to the sandbox stays the server's error whether or not this records it. */
    public void record(AdmissionIdentity identity, Request request, RuntimeException failure) {
        errors.increment();
        log.error(
                "The server refused a review's results: jobId={}, request={}, failure={}",
                identity.jobId(),
                request,
                failure.getClass().getSimpleName());
        var kind =
                PreparationFailure.of(PreparationFailure.Stage.INPUTS, failure).kind();
        String diagnosis = mapper.createObjectNode()
                .put("attempt", identity.attempt())
                .put("request", request.name())
                .put("kind", kind.name())
                .toString();
        try {
            transactions.executeWithoutResult(status -> jobs.recordDiagnosis(
                    identity.jobId(),
                    identity.workspaceId(),
                    identity.attempt(),
                    identity.runId(),
                    SERVER_ERROR_KEY,
                    diagnosis));
        } catch (RuntimeException unrecorded) {
            log.warn(
                    "Could not keep the server's error on its attempt: jobId={}, error={}",
                    identity.jobId(),
                    unrecorded.getClass().getSimpleName());
        }
    }

    /** How this server failed the attempt's results, for its terminal error; null when it kept no such error. */
    static @Nullable String describe(@Nullable JsonNode capture, int attempt) {
        JsonNode error = capture == null ? null : capture.get(SERVER_ERROR_KEY);
        if (error == null || error.path("attempt").asInt(-1) != attempt) return null;
        try {
            var request = Request.valueOf(error.path("request").asString());
            var kind = PreparationFailure.Kind.valueOf(error.path("kind").asString());
            return "The server answered the review's results with its own error when it " + request.phrase + ": "
                    + kind.phrase() + ".";
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }
}
