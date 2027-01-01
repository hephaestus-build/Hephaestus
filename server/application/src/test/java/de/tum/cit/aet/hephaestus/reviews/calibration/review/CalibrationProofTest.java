package de.tum.cit.aet.hephaestus.reviews.calibration.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.ai.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.version.RuntimePackages;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowDrafts;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowDrafts.State;
import de.tum.cit.aet.hephaestus.reviews.calibration.review.dto.CalibrationDTO.CaseDTO;
import de.tum.cit.aet.hephaestus.reviews.calibration.review.dto.CalibrationDTO.SettingDTO;
import de.tum.cit.aet.hephaestus.reviews.review.CalibrationTrials;
import de.tum.cit.aet.hephaestus.reviews.review.OpenCases;
import de.tum.cit.aet.hephaestus.reviews.runtime.TrialHistory;
import de.tum.cit.aet.hephaestus.reviews.runtime.TrialHistory.Report;
import de.tum.cit.aet.hephaestus.reviews.spi.TrialFinished;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class CalibrationProofTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final UUID saved = UUID.randomUUID();
    private final UUID initial = UUID.randomUUID();
    private final Map<String, String> passing = Map.of("left", "MET", "right", "MET");
    private final Map<String, String> failing = Map.of("left", "NOT_MET", "right", "MET");
    private final Map<String, String> practices = Map.of("example", "7");
    private final JsonNode detail = JSON.valueToTree(Map.of("id", "output", "digest", "sha"));

    private Report report(int n, Map<String, String> results, @Nullable BigDecimal cost, List<String> limits) {
        var spec = JSON.createObjectNode()
                .put("mode", n == 1 ? "fault" : "full")
                .put("revision", 1)
                .put("draftRevision", 3)
                .put("practiceVersion", "7")
                .put("base", "1");
        spec.set("practices", JSON.valueToTree(practices));
        var step = JSON.createObjectNode().put("state", n == 1 ? "reused" : "finished");
        step.putArray("path").add("check");
        step.set("detail", detail);
        if (n == 1) {
            step.put("sourceRun", initial.toString());
            step.putArray("sourcePath").add("check");
            spec.put("sourceRun", initial.toString())
                    .put("path", step.path("path").toString());
            spec.set("originalOutput", detail);
        }
        return new Report(
                UUID.randomUUID(),
                n == 0 ? initial : UUID.randomUUID(),
                saved,
                Instant.EPOCH.plusSeconds(n),
                "demo",
                n == 0 ? "1" : "2",
                "digest",
                spec,
                "COMPLETE",
                results,
                Map.of(),
                List.of(step),
                limits,
                cost);
    }

    @Test
    void shouldRequireTheOriginalFaultAndAFreshFullResultForEverySibling() {
        var original = report(0, failing, null, List.of());
        var fault = report(1, passing, null, List.of());
        var full = report(2, passing, null, List.of());
        assertThat(CalibrationProof.repaired(original, fault, full, "MET")).isTrue();
        assertThat(CalibrationProof.repaired(report(0, passing, null, List.of()), fault, full, "MET"))
                .isFalse();
        assertThat(CalibrationProof.repaired(original, report(1, failing, null, List.of()), full, "MET"))
                .isFalse();
        assertThat(CalibrationProof.repaired(original, fault, report(2, Map.of("left", "MET"), null, List.of()), "MET"))
                .isFalse();
        assertThat(CalibrationProof.repaired(
                        original, fault, report(2, passing, null, List.of("OMITTED_EVIDENCE")), "MET"))
                .isFalse();
        assertThat(CalibrationProof.repaired(original, fault, fault, "MET")).isFalse();
        ((ObjectNode) fault.steps().getFirst()).putArray("sourcePath").add("other");
        assertThat(CalibrationProof.repaired(original, fault, full, "MET")).isFalse();
    }

    @Test
    void shouldBindAutomaticAdoptionToTheExactSettingDraftPracticeAndCost() {
        var full = report(2, passing, BigDecimal.ONE, List.of());
        assertThat(CalibrationProof.candidate(full, "demo", "2", 1, 3, "1", practices, "digest"))
                .isTrue();
        assertThat(CalibrationProof.candidate(full, "demo", "2", 2, 3, "1", practices, "digest"))
                .isFalse();
        assertThat(CalibrationProof.candidate(full, "demo", "2", 1, 4, "1", practices, "digest"))
                .isFalse();
        assertThat(CalibrationProof.candidate(full, "demo", "2", 1, 3, null, practices, "digest"))
                .isFalse();
        assertThat(CalibrationProof.candidate(full, "demo", "2", 1, 3, "1", Map.of("other", "7"), "digest"))
                .isFalse();
        assertThat(CalibrationProof.candidate(full, "demo", "2", 1, 3, "1", practices, "other"))
                .isFalse();
        assertThat(CalibrationProof.affordable(List.of(full), BigDecimal.ONE)).isTrue();
        assertThat(CalibrationProof.affordable(List.of(full, full), BigDecimal.ONE))
                .isFalse();
        assertThat(CalibrationProof.affordable(List.of(report(2, passing, null, List.of())), BigDecimal.ONE))
                .isFalse();
    }

    @Test
    void shouldNotReadTheExpectedAnswerForTheCalibrationAgent() {
        var trials = mock(CalibrationTrials.class);
        var history = mock(TrialHistory.class);
        var operations = new CalibrationOperations(
                mock(WorkflowDrafts.class),
                mock(WorkflowAdoption.class),
                trials,
                history,
                mock(WorkflowConversations.class),
                mock(OpenCases.class),
                mock(StandingWorkspaceAccess.class),
                mock(WorkspaceAdminAssurance.class),
                mock(Validator.class),
                mock(RuntimeClient.class),
                JSON);
        var result = report(2, passing, BigDecimal.ONE, List.of());
        when(history.read(8, 3, result.run())).thenReturn(result);
        var view = operations.inspect(8, 3, result.run(), null);
        assertThat(view.expected()).isNull();
        assertThat(view.gains()).isEmpty();
        assertThat(view.regressions()).isEmpty();
        assertThat(view.finding()).isEqualTo("tested");
        verifyNoInteractions(trials);
    }

    @Test
    void shouldPauseTheSettingIfTheExactAnswerIsUnavailableAndRequireAReplacement() {
        var drafts = mock(WorkflowDrafts.class);
        var trials = mock(CalibrationTrials.class);
        var history = mock(TrialHistory.class);
        var service =
                new WorkflowAdoption(drafts, mock(RuntimePackages.class), history, trials, Clock.systemUTC(), JSON);
        var at = Instant.parse("2026-03-04T01:02:03.123456Z");
        var criteria = List.of(new CaseDTO(saved, at.toString()));
        var setting = new SettingDTO("demo", 1, "automatic", criteria, false, BigDecimal.ONE);
        var policy = JSON.createObjectNode();
        policy.set("policy", JSON.valueToTree(setting));
        var state = new State(
                "1",
                "2",
                3,
                1,
                practices,
                JSON.createObjectNode(),
                "2",
                Map.of(),
                null,
                List.of(),
                3L,
                policy,
                List.of());
        when(drafts.read(8, 3, "demo", null, true)).thenReturn(state);
        when(trials.expected(8, 3, saved, at)).thenReturn(Optional.empty());
        service.adoptProven(new TrialFinished(8, 3, initial, "demo"));
        var paused = ArgumentCaptor.forClass(WorkflowDrafts.Decision.class);
        verify(drafts).decide(eq(8L), eq(3L), eq("demo"), eq(state), paused.capture());
        verifyNoInteractions(history);
        assertThat(paused.getValue().version()).isNull();
        assertThat(paused.getValue().adoption()).isNull();
        assertThat(paused.getValue().automatic()).isTrue();
        var frozen = paused.getValue().setting();
        assertThat(frozen.required("paused").asString()).isEqualTo("CASE_UNAVAILABLE_OR_CHANGED");
        assertThat(frozen.at("/policy/revision").asLong()).isEqualTo(2);
        var next = new State(
                "1",
                "2",
                3,
                2,
                practices,
                JSON.createObjectNode(),
                "2",
                Map.of(),
                null,
                List.of(),
                null,
                frozen,
                List.of());
        when(drafts.read(8, 3, "demo", null, true)).thenReturn(next);
        var stale = new SettingDTO("demo", 2, "automatic", criteria, false, BigDecimal.ONE);
        assertThatThrownBy(() -> service.configure(8, 3, stale)).isInstanceOf(InvalidInputException.class);
    }

    @Test
    void shouldEndWithoutAnAdoptionWhenTheWorkflowIsGone() {
        var drafts = mock(WorkflowDrafts.class);
        var trials = new FinishedTrials(new WorkflowAdoption(
                drafts,
                mock(RuntimePackages.class),
                mock(TrialHistory.class),
                mock(CalibrationTrials.class),
                Clock.systemUTC(),
                JSON));
        when(drafts.read(8, 3, "demo", null, true)).thenThrow(new EntityNotFoundException("Workflow", "demo"));

        assertThatCode(() -> trials.on(new TrialFinished(8, 3, initial, "demo")))
                .doesNotThrowAnyException();

        verify(drafts, never()).decide(anyLong(), anyLong(), any(), any(), any());
    }

    @Test
    void shouldRejectMissingOrOverlappingMatchesBeforeWriting() {
        assertThat(CalibrationOperations.replace("abc", "b", "")).isEqualTo("ac");
        for (String find : List.of("", "bb", "aa")) {
            assertThatThrownBy(() -> CalibrationOperations.replace("aaa", find, "b"))
                    .isInstanceOf(InvalidInputException.class);
        }
    }
}
