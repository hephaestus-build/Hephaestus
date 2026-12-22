package de.tum.cit.aet.hephaestus.reviews.job;

import static de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks.afterCommit;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.runtime.PiResultParser;
import de.tum.cit.aet.hephaestus.reviews.runtime.PiResultParser.PracticeScriptRunReport;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ScriptKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ScriptRunStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
@Slf4j
class PracticeScriptRunRecorder {

    private final PiResultParser parser;
    private final ScriptRunRepository runs;
    private final MeterRegistry meterRegistry;
    private final ObjectMapper objectMapper;
    private final ReviewJobAssignments assignments;

    /**
     * Runs inside the attempt's terminal transaction, after the attempt kept its ownership fence, so each attempt
     * writes its runs once. A requeued attempt writes none, except an admitted attempt requeued only to continue its
     * composition: it returned its report, and its requeue transaction records it. The counter moves only when the rows
     * commit.
     *
     * @param report the collected report; {@code null} when the runner wrote none, which records each admissible practice
     *     as {@link ScriptRunStatus#NOT_FINISHED}
     */
    void record(ReviewJob job, byte @Nullable [] report, Instant finishedAt) {
        List<ReviewAssignmentSnapshot> admissible;
        try {
            // The runner is given only the admissible practices, so only they can be missing from its report.
            admissible = assignments.admissible(job);
        } catch (JobPreparationException e) {
            // Without its frozen assignments a run has no practice version to name. The attempt must still end.
            log.warn("Review script runs not recorded, assignments unavailable: jobId={}", job.getId(), e);
            return;
        }
        var admitted = admissible.stream()
                .collect(Collectors.toMap(ReviewAssignmentSnapshot::practiceSlug, Function.identity()));
        long workspaceId = job.getWorkspaceId();
        Map<String, ScriptKind> kinds = new HashMap<>();
        admitted.forEach((slug, assignment) -> kinds.put(
                slug, assignment.practice().definition().script() == null ? ScriptKind.BUILTIN : ScriptKind.CUSTOM));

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
                            run.error(),
                            run.durationMs());
                })
                .toList());
        afterCommit(() -> reported.forEach(run -> scripts(run.status()).increment()));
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

    private Counter scripts(ScriptRunStatus status) {
        return meterRegistry.counter(
                AgentMetrics.AGENT_REVIEW_PRACTICE_SCRIPTS,
                Tags.of("status", status.name().toLowerCase(Locale.ROOT)));
    }
}
