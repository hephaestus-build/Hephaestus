package de.tum.cit.aet.hephaestus.evaluation.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.context.evidence.CaseEvidence;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO.TrialViewDTO;
import de.tum.cit.aet.hephaestus.learning.version.Criteria;
import de.tum.cit.aet.hephaestus.learning.version.WorkflowDrafts;
import de.tum.cit.aet.hephaestus.reviews.review.CalibrationTrials;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialHistory;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class CalibrationCallbacksTest {
    @Test
    void shouldShowTheQuestionAndBasisOfTheSelectedVersionEvenAfterActivationOfAnotherVersion() {
        var conversations = mock(WorkflowConversations.class);
        var operations = mock(CalibrationOperations.class);
        var history = mock(TrialHistory.class);
        var drafts = mock(WorkflowDrafts.class);
        var criteria = mock(Criteria.class);
        var json = JsonMapper.builder().build();
        var calls = new CalibrationCallbacks(
                conversations,
                operations,
                drafts,
                new CalibrationCriteria(criteria, mock()),
                history,
                mock(),
                mock(),
                mock(),
                mock(),
                json);
        var conversation = UUID.randomUUID();
        var binding = new Binding(3, "calibration:" + conversation, 7, 1, "OPERATIONAL");
        var row = mock(WorkflowConversation.class);
        when(row.getWorkflowKey()).thenReturn("work");
        when(conversations.held(eq(3L), eq(7L), eq(conversation), eq(false), any()))
                .thenReturn(row);
        var selected = mock(WorkflowDrafts.State.class);
        when(drafts.read(3, 7, "work", "12", false)).thenReturn(selected);
        when(selected.version()).thenReturn("12");
        when(selected.active()).thenReturn("19");
        var words = json.createObjectNode().put("question", "Is there a test?");
        words.putArray("options").addObject().put("key", "yes").put("label", "Test included");
        var basis = json.createArrayNode();
        basis.addObject().put("text", "Include a test.");
        var asked = new Criteria.Criterion(5, 37, words, basis, Set.of());
        when(criteria.of(3, 12))
                .thenReturn(Optional.of(new Criteria.Questions(json.createArrayNode(), List.of(asked))));
        var body = json.createObjectNode();
        body.putObject("owner").put("kind", "case").put("id", conversation.toString());
        body.putObject("input").put("version", "12");

        var view = calls.invoke(binding, "context", body);

        assertThat(view.path("active").asString()).isEqualTo("19");
        var question = view.at("/criteria/0");
        assertThat(question.path("version").asString()).isEqualTo("37");
        assertThat(question.path("question").asString()).isEqualTo("Is there a test?");
        assertThat(question.at("/options/0/label").asString()).isEqualTo("Test included");
        assertThat(question.path("basis")).isEqualTo(basis);
        assertThat(words.has("basis")).isFalse();

        var run = UUID.randomUUID();
        var saved = UUID.randomUUID();
        when(row.getCaseId()).thenReturn(saved);
        var report = new TrialViewDTO(
                UUID.randomUUID(),
                run,
                "DONE",
                "full",
                "12",
                null,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                null,
                "",
                saved,
                null,
                List.of(),
                "8");
        when(operations.inspect(3, 7, run, null)).thenReturn(report);
        body.putObject("input").put("run", run.toString()).put("version", "19");

        var trial = calls.invoke(binding, "context", body);

        verify(history).requireScope(3, 7, run, "work", saved);
        assertThat(trial.at("/criteria/0")).isEqualTo(question);
    }

    @Test
    void shouldBindTheOperationToTheSessionAndRecheckItsCase() {
        var conversations = mock(WorkflowConversations.class);
        var trials = mock(CalibrationTrials.class);
        var evidence = mock(CaseEvidence.class);
        var json = JsonMapper.builder().build();
        var calls = new CalibrationCallbacks(
                conversations, mock(), mock(), mock(), mock(), trials, evidence, mock(), mock(), json);
        var conversation = UUID.randomUUID();
        var saved = UUID.randomUUID();
        var binding = new Binding(3, "calibration:" + conversation, 7, 1, "OPERATIONAL");
        var row = mock(WorkflowConversation.class);
        when(row.getWorkflowKey()).thenReturn("work");
        when(row.getCaseId()).thenReturn(saved);
        when(conversations.held(eq(3L), eq(7L), eq(conversation), eq(false), any()))
                .thenReturn(row);
        var pin = json.createObjectNode().put("work", "8");
        when(trials.pin(3, 7, saved)).thenReturn(pin);
        var body = json.createObjectNode();
        var owner = body.putObject("owner").put("kind", "case").put("id", conversation.toString());
        var input = body.putObject("input").put("item", "8").put("part", "record");
        var answer = json.createObjectNode().put("state", "opened");
        when(evidence.readCase(any(), eq(saved), eq(pin), eq(input.deepCopy().put("op", "open"))))
                .thenReturn(answer);
        assertThat(calls.kind()).isEqualTo("calibration");
        assertThat(calls.invoke(binding, "open", body)).isEqualTo(answer);
        verify(conversations).scope(3, 7, conversation, "work", saved);
        input.put("op", "search");
        assertThatThrownBy(() -> calls.invoke(binding, "open", body)).isInstanceOf(IllegalArgumentException.class);
        input.remove("op");
        owner.put("id", saved.toString());
        assertThatThrownBy(() -> calls.invoke(binding, "open", body)).isInstanceOf(IllegalArgumentException.class);
    }
}
