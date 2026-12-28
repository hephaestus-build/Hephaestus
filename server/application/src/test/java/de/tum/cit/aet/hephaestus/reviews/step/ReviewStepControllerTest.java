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
import de.tum.cit.aet.hephaestus.reviews.scm.domain.item.ScmCitationVerifier;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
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
    private final ReviewStepController routes =
            new ReviewStepController(steps, json, List.of(new ScmCitationVerifier(json)));
    private final AgentRunFence fence = new AgentRunFence(UUID.randomUUID(), 1L, 1);
    private final SandboxRun run = mock(SandboxRun.class);

    @Test
    void shouldReturnAStoredNullAnswerAndItsSearchedSources() {
        when(run.kind()).thenReturn(AgentRunKind.REVIEW);
        when(run.fence()).thenReturn(fence);
        var id = UUID.randomUUID();
        when(steps.begin(eq(fence), any()))
                .thenReturn(new ReviewSteps.Begun(
                        id, new ReviewSteps.Answer(json.readTree("null"), List.of("scm.pull-request.diff"), 12)));
        var begun = routes.begin(
                run,
                json.createObjectNode()
                        .put("kind", "WORKFLOW")
                        .put("key", "a".repeat(64))
                        .put("input", "b".repeat(64)));
        assertThat(json.writeValueAsString(begun))
                .contains("\"value\":null", "\"searched\":[\"scm.pull-request.diff\"]");
    }

    @Test
    void shouldAcceptTheWireModelAndEffortAndStartTheCall() {
        when(run.kind()).thenReturn(AgentRunKind.REVIEW);
        when(run.fence()).thenReturn(fence);
        var id = UUID.randomUUID();
        when(steps.begin(eq(fence), any())).thenReturn(new ReviewSteps.Begun(id, null));
        routes.begin(
                run,
                json.createObjectNode()
                        .put("kind", "AGENT")
                        .put("key", "a".repeat(64))
                        .put("input", "b".repeat(64))
                        .put("practice", "work")
                        .put("model", "quick")
                        .put("effort", "high"));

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
                "{\"answer\":1,\"searched\":[{}]}"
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
    void shouldKeepTheListedChangeAndRefuseTheStateForOtherSources() {
        when(run.kind()).thenReturn(AgentRunKind.REVIEW);
        when(run.fence()).thenReturn(fence);
        var id = UUID.randomUUID();
        var body = json.readTree("""
                {"answer":null,"read":{"scm.pull-request.diff":{"state":"LISTED"}}}
                """);
        routes.end(run, id, body);
        var end = ArgumentCaptor.forClass(ReviewSteps.Finish.class);
        verify(steps).end(eq(fence), eq(id), end.capture());
        assertThat(end.getValue()
                        .content()
                        .path("read")
                        .path("scm.pull-request.diff")
                        .path("state")
                        .asString())
                .isEqualTo("LISTED");
        assertThatThrownBy(() -> routes.end(run, id, json.readTree("""
                {"answer":null,"read":{"docs.document.core":{"state":"LISTED"}}}
                """)))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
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
