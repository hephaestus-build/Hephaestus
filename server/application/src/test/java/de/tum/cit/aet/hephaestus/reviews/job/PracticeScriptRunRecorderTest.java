package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.runtime.PiResultParser;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ScriptKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ScriptRunStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowInvocation;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.json.JsonMapper;

class PracticeScriptRunRecorderTest extends BaseUnitTest {
    @ParameterizedTest
    @EnumSource(ScriptKind.class)
    void shouldAttributeTheReportToTheFrozenPracticeAndVersion(ScriptKind kind) {
        var runs = mock(ScriptRunRepository.class);
        var assignments = mock(ReviewJobAssignments.class);
        var job = RuntimeReviewTestData.job();
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.admissible(job)).thenReturn(List.of(assignment));
        // A package runs its own code, also when the practice has no script.
        var alone = RuntimeReviewTestData.review(ReviewKind.ITEM, assignment);
        when(assignments.review(job))
                .thenReturn(
                        kind == ScriptKind.CUSTOM
                                ? RuntimeReviewTestData.packaged(alone, new WorkflowInvocation(7, List.of(31L)))
                                : alone);
        var recorded = new ArrayList<ScriptRun>();
        doAnswer(invocation -> {
                    Iterable<ScriptRun> rows = invocation.getArgument(0);
                    rows.forEach(recorded::add);
                    return rows;
                })
                .when(runs)
                .saveAll(any());
        var mapper = new JsonMapper();
        var meters = new SimpleMeterRegistry();
        byte[] report = """
            {"schemaVersion":3,"truncated":false,"practices":[
             {"practiceSlug":"clear-names","program":{"kind":%s},"status":"ok","stopReason":null,
              "calls":{"review":1},"coverageReached":{"reads":0,"truncatedReads":0,"failedReads":0},"durationMs":1}]}
            """.formatted(
                        kind == ScriptKind.CUSTOM
                                ? "\"custom\",\"digest\":\"" + "d".repeat(64) + "\""
                                : "\"builtin\",\"digest\":null")
                .getBytes(StandardCharsets.UTF_8);
        new PracticeScriptRunRecorder(new PiResultParser(mapper, meters), runs, meters, mapper, assignments)
                .record(job, report, Instant.EPOCH, Instant.EPOCH);
        assertThat(recorded).hasSize(1);
        var run = recorded.getFirst();
        assertThat(run.getId().getPracticeId()).isEqualTo(31);
        assertThat(run.getPracticeVersionId()).isEqualTo(32);
        assertThat(run.getWorkspaceId()).isEqualTo(1);
        assertThat(run.getId().getAttempt()).isZero();
        assertThat(run.getStatus()).isEqualTo(ScriptRunStatus.OK);
        assertThat(run.getScriptKind()).isEqualTo(kind);
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "none",
            value = {
                "2026-12-24T10:00:00Z, 90000, 2026-12-24T10:03:30Z",
                "2026-12-24T10:00:00Z, 300000, 2026-12-24T10:00:00Z",
                // A start before its attempt cannot be true.
                "2026-12-24T10:00:00Z, 300001, none",
                "2026-12-24T10:00:00Z, null, none",
                "none, 90000, none"
            })
    void shouldCountTheStartOfAPracticeBackFromTheReport(
            @Nullable Instant attemptStart, String agoMs, @Nullable Instant startedAt) {
        var runs = mock(ScriptRunRepository.class);
        var assignments = mock(ReviewJobAssignments.class);
        var job = RuntimeReviewTestData.job();
        job.setExecutionStartedAt(attemptStart);
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.admissible(job)).thenReturn(List.of(assignment));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        var recorded = new ArrayList<ScriptRun>();
        doAnswer(invocation -> {
                    Iterable<ScriptRun> rows = invocation.getArgument(0);
                    rows.forEach(recorded::add);
                    return rows;
                })
                .when(runs)
                .saveAll(any());
        var mapper = new JsonMapper();
        var meters = new SimpleMeterRegistry();
        byte[] report = """
            {"schemaVersion":3,"truncated":false,"practices":[
             {"practiceSlug":"clear-names","program":{"kind":"builtin","digest":null},"status":"ok","stopReason":null,
              "calls":{"review":1},"coverageReached":{"reads":0,"truncatedReads":0,"failedReads":0},
              "startedAgoMs":%s,"durationMs":1}]}
            """.formatted(agoMs).getBytes(StandardCharsets.UTF_8);

        new PracticeScriptRunRecorder(new PiResultParser(mapper, meters), runs, meters, mapper, assignments)
                .record(job, report, Instant.parse("2026-12-24T10:05:00Z"), Instant.parse("2026-12-24T10:06:00Z"));

        assertThat(recorded).singleElement().satisfies(run -> {
            assertThat(run.getStatus()).isEqualTo(ScriptRunStatus.OK);
            assertThat(run.getStartedAt()).isEqualTo(startedAt);
        });
    }

    @Test
    void shouldStoreTheErrorOfAScriptWithoutTheKeyInIt() {
        var runs = mock(ScriptRunRepository.class);
        var assignments = mock(ReviewJobAssignments.class);
        var job = RuntimeReviewTestData.job();
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.admissible(job)).thenReturn(List.of(assignment));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        var recorded = new ArrayList<ScriptRun>();
        doAnswer(invocation -> {
                    Iterable<ScriptRun> rows = invocation.getArgument(0);
                    rows.forEach(recorded::add);
                    return rows;
                })
                .when(runs)
                .saveAll(any());
        var mapper = new JsonMapper();
        var meters = new SimpleMeterRegistry();
        // Joined here, so that no scanner reads it as a committed key.
        byte[] report = """
            {"schemaVersion":3,"truncated":false,"practices":[
             {"practiceSlug":"clear-names","program":{"kind":"builtin","digest":null},"status":"failed","stopReason":"error",
              "error":"Error: found key %s in App.java","calls":{"review":1},
              "coverageReached":{"reads":0,"truncatedReads":0,"failedReads":0},"durationMs":1}]}
            """.formatted("glpat" + "-" + "a1B2c3D4e5F6g7H8i9J0").getBytes(StandardCharsets.UTF_8);

        new PracticeScriptRunRecorder(new PiResultParser(mapper, meters), runs, meters, mapper, assignments)
                .record(job, report, Instant.EPOCH, Instant.EPOCH);

        assertThat(recorded)
                .singleElement()
                .extracting(ScriptRun::getError)
                .isEqualTo("Error: found key glpat-*** in App.java");
    }

    @ParameterizedTest
    @CsvSource({"off-format,failed", "too-large,too_large"})
    void shouldKeepTheSessionCountsAndCountSizeLimitsSeparately(String stopReason, String meterStatus) {
        var runs = mock(ScriptRunRepository.class);
        var assignments = mock(ReviewJobAssignments.class);
        var job = RuntimeReviewTestData.job();
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.admissible(job)).thenReturn(List.of(assignment));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        var recorded = new ArrayList<ScriptRun>();
        doAnswer(invocation -> {
                    Iterable<ScriptRun> rows = invocation.getArgument(0);
                    rows.forEach(recorded::add);
                    return rows;
                })
                .when(runs)
                .saveAll(any());
        var mapper = new JsonMapper();
        var meters = new SimpleMeterRegistry();
        byte[] report = """
            {"schemaVersion":3,"truncated":false,"practices":[
             {"practiceSlug":"clear-names","program":{"kind":"builtin","digest":null},"status":"failed","stopReason":"%s",
              "calls":{"review":1},
              "reviewSessions":{"modelCalls":6,"evidenceRefusals":4,"formatRefusals":1},
              "coverageReached":{"reads":0,"truncatedReads":0,"failedReads":0},"durationMs":1}]}
            """.formatted(stopReason).getBytes(StandardCharsets.UTF_8);
        new PracticeScriptRunRecorder(new PiResultParser(mapper, meters), runs, meters, mapper, assignments)
                .record(job, report, Instant.EPOCH, Instant.EPOCH);

        assertThat(recorded).hasSize(1);
        assertThat(meters.get(AgentMetrics.AGENT_REVIEW_PRACTICE_SCRIPTS)
                        .tag("status", meterStatus)
                        .counter()
                        .count())
                .isEqualTo(1);
        assertThat(recorded.getFirst().getCalls()).isEqualTo(mapper.readTree("""
            {"review":1,
             "reviewSessions":{"modelCalls":6,"evidenceRefusals":4,"formatRefusals":1}}
            """));
    }

    @Test
    void shouldRegisterEveryStatusAtZeroBeforeTheFirstReport() {
        var mapper = new JsonMapper();
        var meters = new SimpleMeterRegistry();
        var _ = new PracticeScriptRunRecorder(
                new PiResultParser(mapper, meters),
                mock(ScriptRunRepository.class),
                meters,
                mapper,
                mock(ReviewJobAssignments.class));

        assertThat(meters.get(AgentMetrics.AGENT_REVIEW_PRACTICE_SCRIPTS).counters())
                .extracting(counter -> counter.getId().getTag("status"), Counter::count)
                .containsExactlyInAnyOrder(
                        tuple("ok", 0.0),
                        tuple("withheld", 0.0),
                        tuple("failed", 0.0),
                        tuple("not_reached", 0.0),
                        tuple("not_finished", 0.0),
                        tuple("too_large", 0.0));
    }

    @Test
    void shouldRecordEachAdmissiblePracticeAsNotFinishedWhenThereIsNoHostReport() {
        var runs = mock(ScriptRunRepository.class);
        var assignments = mock(ReviewJobAssignments.class);
        var job = RuntimeReviewTestData.job();
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        when(assignments.admissible(job)).thenReturn(List.of(assignment));
        when(assignments.review(job)).thenReturn(RuntimeReviewTestData.review(ReviewKind.ITEM, assignment));
        var recorded = new ArrayList<ScriptRun>();
        doAnswer(invocation -> {
                    Iterable<ScriptRun> rows = invocation.getArgument(0);
                    rows.forEach(recorded::add);
                    return rows;
                })
                .when(runs)
                .saveAll(any());
        var mapper = new JsonMapper();
        var meters = new SimpleMeterRegistry();
        new PracticeScriptRunRecorder(new PiResultParser(mapper, meters), runs, meters, mapper, assignments)
                .record(job, null, Instant.EPOCH, Instant.EPOCH);

        assertThat(recorded).singleElement().satisfies(run -> {
            assertThat(run.getId().getPracticeId()).isEqualTo(31);
            assertThat(run.getPracticeVersionId()).isEqualTo(32);
            assertThat(run.getStatus()).isEqualTo(ScriptRunStatus.NOT_FINISHED);
            assertThat(run.getStopReason()).isNull();
            assertThat(run.getCalls()).isNull();
            assertThat(run.getDurationMs()).isNull();
        });
        assertThat(meters.counter("agent.review.practice_scripts", "status", "not_finished")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void shouldLetTheAttemptEndWithoutRunsWhenItsAssignmentsAreUnavailable() {
        var runs = mock(ScriptRunRepository.class);
        var assignments = mock(ReviewJobAssignments.class);
        var job = RuntimeReviewTestData.job();
        when(assignments.admissible(job))
                .thenThrow(new JobPreparationException(
                        JobPreparationException.Reason.INPUT_CONTRACT_INVALID,
                        "The review is unavailable in this workspace"));
        var mapper = new JsonMapper();
        var meters = new SimpleMeterRegistry();
        var recorder =
                new PracticeScriptRunRecorder(new PiResultParser(mapper, meters), runs, meters, mapper, assignments);

        assertThatCode(() -> recorder.record(job, null, Instant.EPOCH, Instant.EPOCH))
                .doesNotThrowAnyException();
        verifyNoInteractions(runs);
    }
}
