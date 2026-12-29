package de.tum.cit.aet.hephaestus.reviews.step;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewSandboxBinding;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class ReviewStepControllerTest extends BaseUnitTest {
    private final ReviewSteps steps = mock(ReviewSteps.class);
    private final JsonMapper json = new JsonMapper();
    private final ReviewStepController routes = new ReviewStepController(steps, json, mock(ReviewSandboxBinding.class));
    private final AgentRunFence fence = new AgentRunFence(UUID.randomUUID(), 1L, 1);
    private final SandboxRun run = mock(SandboxRun.class);

    @Test
    void shouldReturnAStoredNullAnswerAndFacts() {
        when(run.kind()).thenReturn(AgentRunKind.REVIEW);
        when(run.fence()).thenReturn(fence);
        var id = UUID.randomUUID();
        when(steps.begin(eq(fence), any()))
                .thenReturn(new ReviewSteps.Begun(
                        id, new ReviewSteps.Answer(json.nullNode(), 12, json.readTree("{\"read\":[]}"), null)));
        var begun = routes.begin(run, json.readTree("""
                        {"kind":"WORKFLOW","key":"%s",
                         "asked":{"workflow":"review","practices":["work"],"people":["1"],"args":{"note":"check"}}}
                        """.formatted("a".repeat(64))));
        assertThat(json.writeValueAsString(begun)).contains("\"value\":null", "\"facts\":{\"read\":[]}");
        var call = ArgumentCaptor.forClass(ReviewSteps.Begin.class);
        verify(steps).begin(eq(fence), call.capture());
        assertThat(call.getValue().asked().path("practices").path(0).asString()).isEqualTo("work");
        assertThat(call.getValue().asked().path("people").path(0).asString()).isEqualTo("1");
        assertThat(call.getValue().asked().path("args").path("note").asString()).isEqualTo("check");
    }

    @Test
    void shouldAcceptTheWireModelAndEffortAndStartTheCall() {
        when(run.kind()).thenReturn(AgentRunKind.REVIEW);
        when(run.fence()).thenReturn(fence);
        var id = UUID.randomUUID();
        when(steps.begin(eq(fence), any())).thenReturn(new ReviewSteps.Begun(id, null));
        routes.begin(run, json.readTree("""
                        {"kind":"AGENT","key":"%s","model":"quick","effort":"high",
                         "asked":{"prompt":"Read the work","parts":[]}}
                        """.formatted("a".repeat(64))));

        var call = ArgumentCaptor.forClass(ReviewSteps.Begin.class);
        verify(steps).begin(eq(fence), call.capture());
        assertThat(call.getValue().model()).isEqualTo(ReviewStepView.Model.QUICK);
        assertThat(call.getValue().effort()).isEqualTo(ReviewStepView.Effort.HIGH);
        routes.start(run, id);
        verify(steps).start(fence, id);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"answer\":null,\"failure\":{}}",
                "{\"failure\":{\"reason\":\"UNKNOWN\"}}",
                "{\"failure\":{\"reason\":\"PROVIDER_AWAY\",\"message\":\"No provider\"}}",
                "{\"failure\":{\"reason\":\"INTERRUPTED\",\"message\":\"Interrupted\"}}",
                "{\"answer\":1,\"did\":[{}]}"
            })
    void shouldRefuseAnInvalidEnd(String body) {
        when(run.kind()).thenReturn(AgentRunKind.REVIEW);
        assertThatThrownBy(() -> routes.end(run, UUID.randomUUID(), json.readTree(body)))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        verifyNoInteractions(steps);
    }

    @Test
    void shouldKeepWorkflowFactsAndToolFailures() {
        when(run.kind()).thenReturn(AgentRunKind.REVIEW);
        when(run.fence()).thenReturn(fence);
        var id = UUID.randomUUID();
        var body = json.readTree("""
                {"answer":null,"facts":{"read":[{"source":"docs.document.core","read":1,"of":2,"missed":["section"]}],
                "agents":{"asked":2,"failed":1},"notCaptured":[]},
                 "did":[{"at":1,"tool":"read","on":"file","failed":true}]}
                """);
        routes.end(run, id, body);
        var end = ArgumentCaptor.forClass(ReviewSteps.Finish.class);
        verify(steps).end(eq(fence), eq(id), end.capture());
        assertThat(end.getValue().content().path("facts"))
                .hasToString(body.path("facts").toString());
        assertThat(end.getValue().content().path("did"))
                .hasToString(body.path("did").toString());
    }

    @Test
    void shouldRefuseMoreThanTwoHundredMissedNames() {
        when(run.kind()).thenReturn(AgentRunKind.REVIEW);
        var body = json.createObjectNode();
        body.putNull("answer");
        var missed = body.putObject("facts").putArray("read").addObject().putArray("missed");
        for (int i = 0; i < 201; i++) missed.add("section " + i);
        assertThatThrownBy(() -> routes.end(run, UUID.randomUUID(), body))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        verifyNoInteractions(steps);
    }

    @Test
    void shouldMaskAnswersBeforeTheyReachTheJournal() {
        when(run.kind()).thenReturn(AgentRunKind.REVIEW);
        when(run.fence()).thenReturn(fence);
        var id = UUID.randomUUID();
        String key = "ghp_" + "aB12".repeat(9);
        var body = json.createObjectNode().put("answer", key);
        body.putArray("refused").addObject().put("at", 1).put("answer", key).put("reason", key);
        routes.end(run, id, body);
        var end = ArgumentCaptor.forClass(ReviewSteps.Finish.class);
        verify(steps).end(eq(fence), eq(id), end.capture());
        assertThat(json.writeValueAsString(end.getValue().content())).doesNotContain(key);
    }
}
