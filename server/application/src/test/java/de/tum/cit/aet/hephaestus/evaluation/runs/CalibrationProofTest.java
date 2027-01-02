package de.tum.cit.aet.hephaestus.evaluation.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.signin.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO.EditDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.runs.CalibrationTrials;
import de.tum.cit.aet.hephaestus.reviews.runs.OpenCases;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialHistory;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialHistory.Report;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.TrialFinished;
import de.tum.cit.aet.hephaestus.reviews.workflows.RuntimePackages;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowDrafts;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowDrafts.State;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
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

    /** A workflow is its questions, its method, or both. Each edit compiles all of it. */
    @Test
    void shouldCompileAndSaveTheCriteriaOfAWorkflowWithAndWithoutItsOwnMethod() {
        var drafts = mock(WorkflowDrafts.class);
        var client = mock(RuntimeClient.class);
        var operations = new CalibrationOperations(
                drafts,
                mock(WorkflowAdoption.class),
                mock(CalibrationTrials.class),
                mock(TrialHistory.class),
                mock(WorkflowConversations.class),
                mock(OpenCases.class),
                mock(StandingWorkspaceAccess.class),
                mock(WorkspaceAdminAssurance.class),
                mock(Validator.class),
                client,
                JSON);
        var declarations = JSON.createObjectNode();
        var files = Map.of("criteria.json", "{\"name\":\"Old\"}", "workflow.ts", "method");
        when(drafts.read(8, 3, "demo", null, false))
                .thenReturn(new State(
                        null,
                        null,
                        0,
                        0,
                        practices,
                        declarations,
                        null,
                        files,
                        null,
                        List.of(),
                        null,
                        null,
                        List.of()));
        var compiled = JSON.createObjectNode().put("source", "standard");
        when(client.compile(anyLong(), anyLong(), any(), any(), any(), any())).thenReturn(compiled);
        when(drafts.edit(anyLong(), anyLong(), any(), any())).thenReturn(true);

        var written = Map.of("criteria.json", "{\"name\":\"New\"}");
        assertThat(operations.save(8, 3, edit("write", written, null, null, null)))
                .isTrue();
        verify(client).compile(8, 3, "demo", null, JSON.readTree("{\"name\":\"New\"}"), declarations);
        verify(drafts).edit(8, 3, "demo", new WorkflowDrafts.Edit(null, 0, practices, written, compiled));

        assertThat(operations.save(8, 3, edit("replace", null, "criteria.json", "Old", "Better")))
                .isTrue();
        verify(client).compile(8, 3, "demo", "method", JSON.readTree("{\"name\":\"Better\"}"), declarations);

        for (var refused : List.of(
                edit("write", Map.of("criteria.json", "{"), null, null, null),
                edit("write", Map.of("notes.md", "text"), null, null, null),
                edit("replace", null, "notes.md", "Old", "Better")))
            assertThatThrownBy(() -> operations.save(8, 3, refused)).isInstanceOf(InvalidInputException.class);
    }

    private EditDTO edit(
            String op,
            @Nullable Map<String, String> files,
            @Nullable String path,
            @Nullable String find,
            @Nullable String replacement) {
        return new EditDTO("demo", null, 0L, op, files, path, find, replacement, null, practices);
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
