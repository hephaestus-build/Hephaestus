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
import de.tum.cit.aet.hephaestus.reviews.review.CalibrationTrials;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class CalibrationCallbacksTest {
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
