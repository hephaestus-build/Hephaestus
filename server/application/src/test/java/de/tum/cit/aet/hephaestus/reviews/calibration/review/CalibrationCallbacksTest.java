package de.tum.cit.aet.hephaestus.reviews.calibration.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.reviews.review.CalibrationTrials;
import de.tum.cit.aet.hephaestus.work.evidence.CaseEvidence;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class CalibrationCallbacksTest {
    @Test
    void shouldBindTheOperationToTheSessionAndRecheckItsCase() {
        var sessions = mock(CalibrationSessions.class);
        var trials = mock(CalibrationTrials.class);
        var evidence = mock(CaseEvidence.class);
        var json = JsonMapper.builder().build();
        var calls = new CalibrationCallbacks(
                sessions, mock(), mock(), mock(), mock(), trials, evidence, mock(), mock(), json);
        var session = UUID.randomUUID();
        var saved = UUID.randomUUID();
        var binding = new Binding(3, "calibration:" + session, 7, 1, "OPERATIONAL");
        var row = mock(CalibrationSession.class);
        when(row.getWorkflowKey()).thenReturn("work");
        when(row.getCaseId()).thenReturn(saved);
        when(sessions.held(eq(3L), eq(7L), eq(session), eq(false), any())).thenReturn(row);
        var pin = json.createObjectNode().put("work", "8");
        when(trials.pin(3, 7, saved)).thenReturn(pin);
        var body = json.createObjectNode();
        var owner = body.putObject("owner").put("kind", "case").put("id", session.toString());
        var input = body.putObject("input").put("item", "8").put("part", "record");
        var answer = json.createObjectNode().put("state", "opened");
        when(evidence.readCase(any(), eq(saved), eq(pin), eq(input.deepCopy().put("op", "open"))))
                .thenReturn(answer);
        assertThat(calls.kind()).isEqualTo("calibration");
        assertThat(calls.invoke(binding, "open", body)).isEqualTo(answer);
        verify(sessions).scope(3, 7, session, "work", saved);
        input.put("op", "search");
        assertThatThrownBy(() -> calls.invoke(binding, "open", body)).isInstanceOf(IllegalArgumentException.class);
        input.remove("op");
        owner.put("id", saved.toString());
        assertThatThrownBy(() -> calls.invoke(binding, "open", body)).isInstanceOf(IllegalArgumentException.class);
    }
}
