package de.tum.cit.aet.hephaestus.agent.composer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agent.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.agent.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.agent.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.agent.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStore;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * A private destination that its session opened can close before the session's next tool call, because each call reads
 * the admission again. The call then answers the model and records the honest reason; it never fails the request.
 */
@Tag("unit")
class CompositionClosedDestinationTest {

    @Test
    void shouldRecordARefusedCloseWhenTheCumulativeReviewChecksAreFull() throws Exception {
        var server = allPending();
        refuse(server, CloseRefusal.CHECKS_FULL);
        var meters = new SimpleMeterRegistry();
        assertThat(server.closing(meters).close(server.job, identity(server), Map.of()))
                .isNull();
        assertThat(meters.get(AgentMetrics.AGENT_JOB_COMPOSITION_STOPPED)
                        .tags("cause", "no_decision", "outcome", "unrecorded")
                        .counter()
                        .count())
                .isGreaterThan(0);
        verify(server.admission).markCompositionUnrecorded(identity(server));
    }

    private enum CloseRefusal {
        RETRYABLE,
        CHECKS_FULL,
        LAST_ATTEMPT
    }

    @ParameterizedTest
    @EnumSource(CloseRefusal.class)
    void shouldCloseAllPendingWorkThroughTheGateway(CloseRefusal refusal) throws Exception {
        var server = allPending();
        refuse(server, refusal);
        var outcome = ComposerReplay.node(server, request -> new ModelAnswer(503, new byte[0], null), false);

        assertThat(outcome.calls().isEmpty()).isTrue();
        assertThat(outcome.packages().isEmpty()).isTrue();
        if (refusal == CloseRefusal.RETRYABLE) {
            assertThat(outcome.handedOn()).isEqualTo("UNEXPECTED");
            verify(server.admission, never()).markCompositionUnrecorded(any());
        } else {
            assertThat(outcome.handedOn()).isNull();
            verify(server.admission).markCompositionUnrecorded(identity(server));
        }
    }

    private static ComposerReplay.Server allPending() throws Exception {
        var replay = ComposerReplay.load("resumed-private");
        replay.putObject("earlierDecisions");
        var basis = ComposerReplay.basis(replay);
        ((ObjectNode) basis.admission()).withObject("/practicePageSupport").put("state", "REFUSED");
        var server = new ComposerReplay.Server(basis);
        var read = server.compositionAdmissions.compositionAdmission(server.job);
        var eligible = read.response().admitted().stream()
                .filter(row -> row.outcome() == ResultOutcome.NOT_MET)
                .toList();
        when(server.compositionAdmissions.compositionAdmission(server.job))
                .thenReturn(new CompositionAdmissions.CompositionAdmission(
                        read.response(),
                        eligible.stream()
                                .flatMap(row -> row.problems().stream())
                                .map(problem -> problem.id())
                                .collect(Collectors.toSet()),
                        Map.of(
                                FeedbackDestination.CONVERSATION,
                                eligible.stream().map(row -> row.resultId()).toList())));
        return server;
    }

    private static void refuse(ComposerReplay.Server server, CloseRefusal refusal) {
        if (refusal == CloseRefusal.LAST_ATTEMPT) RuntimeJobTestData.spent(server.job, server.capacity.reviewRetries());
        var bound = refusal == CloseRefusal.CHECKS_FULL
                ? new FeedbackStore.ChecksFull("Composition history exceeds the review checks limit.")
                : null;
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Could not record the feedback.", bound))
                .when(server.admission)
                .publishPackage(any(), any());
    }

    @Test
    void shouldPublishTheAnsweredWithholdingInTheSamePrivatePackage() throws Exception {
        var replay = ComposerReplay.load("resumed-private");
        replay.putObject("earlierDecisions");
        var server = new ComposerReplay.Server(ComposerReplay.basis(replay));
        var read = server.compositionAdmissions.compositionAdmission(server.job);
        var answered = read.response().admitted().get(1);
        var destination = FeedbackDestination.CONVERSATION;
        when(server.compositionAdmissions.compositionAdmission(server.job))
                .thenReturn(new CompositionAdmissions.CompositionAdmission(
                        read.response(),
                        Set.of(answered.problems().getFirst().id()),
                        Map.of(destination, List.of(answered.resultId()))));
        var identity = new ResultAdmissionService.AdmissionIdentity(
                server.job.getId(), server.job.getWorkspaceId(), server.job.getAttempt(), ComposerReplay.RUN);
        assertThat(server.closing()
                        .close(
                                server.job,
                                identity,
                                Map.of(
                                        destination,
                                        CompositionStop.DEADLINE,
                                        FeedbackDestination.PRACTICE_PAGE,
                                        CompositionStop.DEADLINE)))
                .isEqualTo(CompositionStop.DEADLINE);
        assertThat(server.accepted).isEmpty();
        var sessions = server.sessions();
        assertThat(sessions.next(
                        server.job, identity, Set.of(FeedbackDestination.ON_WORK, FeedbackDestination.PRACTICE_PAGE)))
                .hasValueSatisfying(next -> assertThat(((CompositionSessions.Session) next).destination())
                        .isEqualTo(destination));
        var deadline = Instant.now().plusSeconds(60);
        var arguments = replay.path("responses").path(2).path("arguments");
        var checked = sessions.tool(
                server.job,
                identity,
                new CompositionSessions.ToolCall(destination, "check", "check_package", arguments, null, deadline));
        verify(server.admission)
                .checkPackage(
                        eq(identity),
                        argThat(batch -> batch.composition().size() == 2
                                && batch.basisResultIds().contains(answered.resultId())));
        var mapper = new JsonMapper();
        var receipt = mapper.readTree(checked.text());
        var publish = JsonNodeFactory.instance
                .objectNode()
                .put("draftId", receipt.path("draftId").asString());
        var published = sessions.tool(
                server.job,
                identity,
                new CompositionSessions.ToolCall(destination, "publish", "publish_package", publish, null, deadline));

        assertThat(published.published()).as(published.text()).isTrue();
        assertThat(server.accepted).singleElement().satisfies(batch -> {
            assertThat(batch.composition())
                    .extracting(piece -> piece.withheldReason())
                    .containsExactly(FeedbackStopReason.COMPOSER_WITHHELD, FeedbackStopReason.NOTHING_NEW);
            assertThat(batch.composition().getLast().resultIds()).containsExactly(answered.resultId());
        });
        var publishedReceipt = mapper.readTree(published.text());
        assertThat(publishedReceipt.path("feedbackIds").size()).isEqualTo(1);
        assertThat(publishedReceipt.has("digest")).isFalse();
    }

    @Test
    void shouldCheckPublishAndCloseAConversationBatchWithThirtyPendingPractices() throws Exception {
        var replay = ComposerReplay.load("resumed-private");
        replay.putObject("earlierDecisions");
        var basis = ComposerReplay.basis(replay);
        var input = (ObjectNode) basis.admission();
        input.withObject("/practicePageSupport").put("state", "REFUSED");
        var admitted = input.withArray("admitted");
        var conversation = input.withObject("/conversationEligibility").withArray("results");
        var template = (ObjectNode) admitted.get(1);
        IntStream.range(1, 30).forEach(i -> {
            var result = UUID.randomUUID().toString();
            var added = template.deepCopy().put("resultId", result).put("practiceSlug", "pending-" + i);
            ((ObjectNode) added.withArray("problems").get(0))
                    .put("id", UUID.randomUUID().toString());
            admitted.add(added);
            conversation.addObject().put("resultId", result).put("decision", "ADMIT");
        });
        var server = new ComposerReplay.Server(basis);
        var read = server.compositionAdmissions.compositionAdmission(server.job);
        var destination = FeedbackDestination.CONVERSATION;
        var pending = read.response().admitted().stream()
                .skip(1)
                .filter(row -> row.outcome() == ResultOutcome.NOT_MET)
                .toList();
        assertThat(pending).hasSize(30);
        when(server.compositionAdmissions.compositionAdmission(server.job))
                .thenReturn(new CompositionAdmissions.CompositionAdmission(
                        read.response(),
                        pending.stream()
                                .flatMap(result -> result.problems().stream())
                                .map(problem -> problem.id())
                                .collect(Collectors.toSet()),
                        Map.of(
                                destination,
                                pending.stream()
                                        .map(result -> result.resultId())
                                        .toList())));

        var sessions = server.sessions();
        var identity = identity(server);
        var deadline = Instant.now().plusSeconds(60);
        var checked = sessions.tool(
                server.job,
                identity,
                new CompositionSessions.ToolCall(
                        destination,
                        "check",
                        "check_package",
                        replay.path("responses").path(2).path("arguments"),
                        null,
                        deadline));
        verify(server.admission)
                .checkPackage(eq(identity), argThat(batch -> batch.composition().size() == 31));
        var id = new JsonMapper().readTree(checked.text()).path("draftId").asString();
        assertThat(sessions.tool(
                                server.job,
                                identity,
                                new CompositionSessions.ToolCall(
                                        destination,
                                        "publish",
                                        "publish_package",
                                        JsonNodeFactory.instance.objectNode().put("draftId", id),
                                        null,
                                        deadline))
                        .published())
                .isTrue();
        assertThat(server.closing().close(server.job, identity, Map.of())).isNull();
        assertThat(server.accepted)
                .singleElement()
                .satisfies(batch -> assertThat(batch.composition()).hasSize(31));
    }

    private static ResultAdmissionService.AdmissionIdentity identity(ComposerReplay.Server server) {
        return new ResultAdmissionService.AdmissionIdentity(
                server.job.getId(), server.job.getWorkspaceId(), server.job.getAttempt(), ComposerReplay.RUN);
    }

    @Test
    void shouldStopTheSessionAndRecordRoutingUnavailableWhenTheRoutingReadFailsAfterTheSessionOpened()
            throws Exception {
        var basis = ComposerReplay.basis(ComposerReplay.load("resumed-private"));
        var server = new ComposerReplay.Server(basis);
        var sessions = server.sessions();
        var identity = new ResultAdmissionService.AdmissionIdentity(
                server.job.getId(), server.job.getWorkspaceId(), server.job.getAttempt(), ComposerReplay.RUN);
        var session =
                (CompositionSessions.Session) sessions.next(server.job, identity, Set.of(FeedbackDestination.ON_WORK))
                        .orElseThrow();
        var destination = session.destination();
        assertThat(destination).isNotEqualTo(FeedbackDestination.ON_WORK);

        // The destination's routing read fails between the session's start and its first check.
        boolean page = destination == FeedbackDestination.PRACTICE_PAGE;
        var read = (ObjectNode) basis.admission().path(page ? "practicePageSupport" : "conversationEligibility");
        read.put("state", "UNAVAILABLE");
        read.putArray(page ? "practices" : "results");
        var answer = sessions.tool(
                server.job,
                identity,
                new CompositionSessions.ToolCall(
                        destination,
                        "call-1",
                        "check_package",
                        JsonNodeFactory.instance.objectNode(),
                        session.publicationContext(),
                        Instant.now().plusSeconds(60)));

        assertThat(answer.published()).isFalse();
        assertThat(answer.text()).contains("cannot be read now");
        assertThat(server.closing().close(server.job, identity, Map.of()))
                .isEqualTo(CompositionStop.ROUTING_UNAVAILABLE);
    }

    @Test
    void shouldStopTheSessionWithUnexpectedWhenTheServerFailsDuringATool() throws Exception {
        var basis = ComposerReplay.basis(ComposerReplay.load("resumed-private"));
        var server = new ComposerReplay.Server(basis);
        var sessions = server.sessions();
        var identity = new ResultAdmissionService.AdmissionIdentity(
                server.job.getId(), server.job.getWorkspaceId(), server.job.getAttempt(), ComposerReplay.RUN);
        var session =
                (CompositionSessions.Session) sessions.next(server.job, identity, Set.of(FeedbackDestination.ON_WORK))
                        .orElseThrow();

        // A read the server cannot interpret stands in for any defect of the server during the call.
        ((ObjectNode) basis.admission().path("practicePageSupport")).put("state", "NOT_A_STATE");
        var answer = sessions.tool(
                server.job,
                identity,
                new CompositionSessions.ToolCall(
                        session.destination(),
                        "call-1",
                        "check_package",
                        JsonNodeFactory.instance.objectNode(),
                        session.publicationContext(),
                        Instant.now().plusSeconds(60)));

        assertThat(answer.published()).isFalse();
        assertThat(answer.ending()).isEqualTo(CompositionSessions.Ending.STOPPED);
        assertThat(answer.stop()).isEqualTo(CompositionStop.UNEXPECTED);
    }
}
