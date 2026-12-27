package de.tum.cit.aet.hephaestus.reviews.job;

import static de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks.afterCommit;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.runtime.PiResultParser;
import de.tum.cit.aet.hephaestus.reviews.runtime.PiResultParser.PracticeScriptRunReport;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ScriptKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ScriptRunStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ScriptStopReason;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnAgentRuntime
@Slf4j
class PracticeScriptRunRecorder {

    /** A size limit is not an execution fault, so it has its own status. */
    private static final String TOO_LARGE = "too_large";

    private final PiResultParser parser;
    private final ScriptRunRepository runs;
    private final ObjectMapper objectMapper;
    private final ReviewJobAssignments assignments;
    private final Map<String, Counter> scripts;

    PracticeScriptRunRecorder(
            PiResultParser parser,
            ScriptRunRepository runs,
            MeterRegistry meterRegistry,
            ObjectMapper objectMapper,
            ReviewJobAssignments assignments) {
        this.parser = parser;
        this.runs = runs;
        this.objectMapper = objectMapper;
        this.assignments = assignments;
        // Every status registers at start, so a rate over it has a zero sample before the first report.
        this.scripts = Stream.concat(
                        Stream.of(ScriptRunStatus.values())
                                .map(status -> status.name().toLowerCase(Locale.ROOT)),
                        Stream.of(TOO_LARGE))
                .collect(Collectors.toUnmodifiableMap(
                        status -> status,
                        status -> Counter.builder(AgentMetrics.AGENT_REVIEW_PRACTICE_SCRIPTS)
                                .description("Practices that a sandbox received, by status")
                                .tag("status", status)
                                .register(meterRegistry)));
    }

    /**
     * Runs inside the attempt's terminal transaction, after the attempt kept its ownership fence, so each attempt
     * writes its runs once. A requeued attempt writes none, except an admitted attempt requeued only to continue its
     * composition: it returned its report, and its requeue transaction records it. The counter moves only when the rows
     * commit.
     *
     * @param report the collected report; {@code null} when the runner wrote none, which records each admissible practice
     *     as {@link ScriptRunStatus#NOT_FINISHED}
     * @param receivedAt when the report arrived, which the start of each practice is counted back from
     */
    void record(ReviewJob job, byte @Nullable [] report, Instant receivedAt, Instant finishedAt) {
        List<ReviewAssignmentSnapshot> admissible;
        ReviewSnapshot review;
        try {
            // The runner is given only the admissible practices, so only they can be missing from its report.
            admissible = assignments.admissible(job);
            review = assignments.review(job);
        } catch (JobPreparationException e) {
            // Without its frozen assignments a run has no practice version to name. The attempt must still end.
            log.warn("Review script runs not recorded, assignments unavailable: jobId={}", job.getId(), e);
            return;
        }
        var admitted = admissible.stream()
                .collect(Collectors.toMap(ReviewAssignmentSnapshot::practiceSlug, Function.identity()));
        long workspaceId = job.getWorkspaceId();
        Map<String, ScriptKind> kinds = new HashMap<>();
        admitted.forEach((slug, assignment) -> {
            var practice = assignment.practice();
            boolean ownCode = practice.definition().script() != null
                    || review.runOf(practice.practiceId()).isPresent();
            kinds.put(slug, ownCode ? ScriptKind.CUSTOM : ScriptKind.BUILTIN);
        });

        List<PracticeScriptRunReport> reported = parser.parsePracticeScriptReport(report, kinds);
        runs.saveAll(reported.stream()
                .map(run -> {
                    var assignment = Objects.requireNonNull(admitted.get(run.practiceSlug()));
                    return new ScriptRun(
                            job.getId(),
                            job.getAttempt(),
                            assignment.practice().practiceId(),
                            workspaceId,
                            assignment.practice().practiceVersionId(),
                            run.status(),
                            run.programKind(),
                            run.stopReason(),
                            calls(run),
                            finishedAt,
                            shownError(run),
                            startedAt(job, run, receivedAt),
                            run.durationMs());
                })
                .toList());
        afterCommit(() -> reported.forEach(run -> scripts(run).increment()));
    }

    /** The sandbox says how long ago, not when, so its clock does not matter. A start before the attempt is false. */
    private static @Nullable Instant startedAt(ReviewJob job, PracticeScriptRunReport run, Instant receivedAt) {
        Integer agoMs = run.startedAgoMs();
        Instant attemptStart = job.getExecutionStartedAt();
        if (agoMs == null || attemptStart == null) return null;
        Instant startedAt = receivedAt.minusMillis(agoMs);
        return startedAt.isBefore(attemptStart) ? null : startedAt;
    }

    /** Staff read the error, and a program can put a key that it found into it. The masked text never grows. */
    private static @Nullable String shownError(PracticeScriptRunReport run) {
        String error = run.error();
        return error == null ? null : CredentialForm.withoutValues(error);
    }

    // The column has no schema of its own; the runner's review-session counts sit beside the host's calls.
    private @Nullable JsonNode calls(PracticeScriptRunReport run) {
        if (run.calls() == null) return null;
        ObjectNode calls = objectMapper.valueToTree(run.calls());
        if (run.reviewSessions() != null) {
            calls.set(ScriptRun.REVIEW_SESSIONS, objectMapper.valueToTree(run.reviewSessions()));
        }
        return calls;
    }

    private Counter scripts(PracticeScriptRunReport run) {
        // A started script keeps its stop reason in the trace.
        String status = run.stopReason() == ScriptStopReason.TOO_LARGE
                ? TOO_LARGE
                : run.status().name().toLowerCase(Locale.ROOT);
        return Objects.requireNonNull(scripts.get(status));
    }
}
