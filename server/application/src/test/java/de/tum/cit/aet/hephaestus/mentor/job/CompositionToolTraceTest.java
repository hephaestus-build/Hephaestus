package de.tum.cit.aet.hephaestus.mentor.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.basis.PrivateSources;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewCompositionBasisRepository;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

/** A composition reads back only what its own attempt's tool calls decided, and never moves the retained files. */
@Tag("unit")
class CompositionToolTraceTest {
    private final JsonMapper mapper = new JsonMapper();
    private final ResultAdmissionService admission = mock(ResultAdmissionService.class);
    private final ReviewCompositionBasisRepository bases = mock(ReviewCompositionBasisRepository.class);
    private final ReviewCompositionContinuation continuation = mock(ReviewCompositionContinuation.class);
    private final CompositionToolTrace trace = new CompositionToolTrace(admission, bases, continuation, mapper);
    /** The trace as the basis row holds it. */
    private ArrayNode tools = mapper.createArrayNode();

    @BeforeEach
    void storeTheTraceInMemory() {
        when(bases.findTrace(anyLong(), any())).thenAnswer(call -> Optional.of(tools.toString()));
        doAnswer(call -> {
                    tools.add(mapper.readTree(call.<String>getArgument(2)));
                    return 1;
                })
                .when(bases)
                .appendTool(anyLong(), any(), anyString());
    }

    @Test
    void shouldKeepTheReadsOfOneAttemptAndPrivateDestinationTogether() {
        var job = RuntimeReviewTestData.job();
        var identity = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1L, 1, UUID.randomUUID());
        var next = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1L, 2, UUID.randomUUID());
        when(admission.ownedJob(identity)).thenReturn(job);
        when(admission.ownedJob(next)).thenReturn(job);
        var page = FeedbackDestination.PRACTICE_PAGE;
        var first = new PrivateSources(Set.of(UUID.randomUUID()), Set.of(), true);
        var second = new PrivateSources(Set.of(), Set.of(UUID.randomUUID()), false);
        assertThat(trace.sources(identity, page, null)).isNull();
        trace.recordSources(identity, page, null, first);
        trace.recordSources(identity, page, null, first);
        trace.recordSources(identity, page, null, second);
        assertThat(tools).hasSize(2);
        assertThat(trace.sources(identity, page, null)).isEqualTo(first.union(second));
        assertThat(trace.decisions(identity)).isEmpty();
        assertThat(trace.sources(identity, FeedbackDestination.CONVERSATION, null))
                .isNull();
        assertThat(trace.sources(next, page, null)).isNull();
        trace.recordSources(identity, page, "another", second);
        assertThat(trace.sources(identity, page, "another")).isEqualTo(second);
        assertThat(trace.sources(identity, page, "unknown")).isNull();
    }

    @Test
    void shouldCountOnlyToolCallsWhenAReadSharesTheirTrace() {
        var job = RuntimeReviewTestData.job();
        var identity = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1L, 1, UUID.randomUUID());
        when(admission.ownedJob(identity)).thenReturn(job);
        var page = FeedbackDestination.PRACTICE_PAGE;
        var check = new CompositionToolTrace.Decision(page, "draft", mapper.createObjectNode(), false, null);
        var publish = new CompositionToolTrace.Decision(page, "draft", null, true, null);
        trace.record(identity, "check", "check_package", mapper.createObjectNode(), "checked", check);
        trace.recordSources(identity, page, null, new PrivateSources(Set.of(UUID.randomUUID()), Set.of(), true));
        trace.record(identity, "publish", "publish_package", mapper.createObjectNode(), "accepted", publish);

        assertThat(tools).hasSize(3);
        assertThat(trace.decisions(identity)).containsExactly(check, publish);
    }

    @Test
    void shouldKeepOnlyTheDecisionAndNeverFailWhenTheTraceIsFull() {
        var job = RuntimeReviewTestData.job();
        var identity = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1L, 1, UUID.randomUUID());
        when(admission.ownedJob(identity)).thenReturn(job);
        var words = mapper.createObjectNode().put("summary", "w".repeat(8 * 1024));

        // Room for a decision, not for the check's words and package.
        tools = filled(1024);
        trace.record(
                identity,
                "check",
                "check_package",
                words,
                "checked",
                new CompositionToolTrace.Decision(FeedbackDestination.PRACTICE_PAGE, "draft", words, false, null));
        assertThat(trace.decisions(identity))
                .containsExactly(new CompositionToolTrace.Decision(
                        FeedbackDestination.PRACTICE_PAGE, "draft", null, false, null));

        // No room at all: the call is not traced, and the composition goes on.
        tools = filled(16);
        trace.record(
                identity,
                "publish",
                "publish_package",
                mapper.createObjectNode().put("draftId", "draft"),
                "accepted",
                new CompositionToolTrace.Decision(FeedbackDestination.PRACTICE_PAGE, "draft", null, true, null));
        assertThat(trace.decisions(identity)).isEmpty();
        assertThat(tools.toString().length()).isLessThanOrEqualTo((int) JobEvidenceFiles.TRACE_BYTE_BUDGET);
    }

    /** A draft can be refused because it repeats a key. The trace then keeps what was refused, not the key. */
    @Test
    void shouldKeepNoKeyOfARefusedDraftInTheTrace() {
        var job = RuntimeReviewTestData.job();
        var identity = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1L, 1, UUID.randomUUID());
        when(admission.ownedJob(identity)).thenReturn(job);
        var key = "glpat" + "-" + "a1B2c3D4e5F6g7H8i9J0";

        trace.record(
                identity,
                "check",
                "check_package",
                mapper.createObjectNode().put("body", "Revoke " + key + " first."),
                "refused: " + key,
                new CompositionToolTrace.Decision(FeedbackDestination.PRACTICE_PAGE, "draft", null, false, null));

        assertThat(tools.at("/0/arguments/body").asString()).isEqualTo("Revoke glpat-*** first.");
        assertThat(tools.at("/0/outcome").asString()).isEqualTo("refused: glpat-***");
    }

    @Test
    void shouldCheckCustodyAndNeverReadTheRetainedFilesWhenItRecordsAndReadsACall() {
        var job = RuntimeReviewTestData.job();
        var identity = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1L, 1, UUID.randomUUID());
        when(admission.ownedJob(identity)).thenReturn(job);

        trace.record(
                identity,
                "check",
                "check_package",
                mapper.createObjectNode(),
                "checked",
                new CompositionToolTrace.Decision(FeedbackDestination.ON_WORK, "draft", null, false, null));

        assertThat(trace.decisions(identity))
                .containsExactly(
                        new CompositionToolTrace.Decision(FeedbackDestination.ON_WORK, "draft", null, false, null));
        verify(continuation, times(2)).requireRetained(job);
        verify(bases, never()).findByWorkspaceIdAndJobId(anyLong(), any());
    }

    @Test
    void shouldAnswerThatTheInputsAreGoneWhenRetentionRemovedTheRowAfterTheCustodyCheck() {
        var job = RuntimeReviewTestData.job();
        var identity = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1L, 1, UUID.randomUUID());
        when(admission.ownedJob(identity)).thenReturn(job);
        when(bases.findTrace(anyLong(), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> trace.decisions(identity))
                .isInstanceOfSatisfying(
                        ReviewCompositionContinuation.InputsUnavailableException.class,
                        gone -> assertThat(gone.erased()).isFalse());
    }

    @Test
    void shouldNeverReportACallAsRecordedWhenItsTraceEntryFoundNoRow() {
        var job = RuntimeReviewTestData.job();
        var identity = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1L, 1, UUID.randomUUID());
        when(admission.ownedJob(identity)).thenReturn(job);
        when(bases.appendTool(anyLong(), any(), anyString())).thenReturn(0);

        assertThatThrownBy(() -> trace.record(
                        identity,
                        "publish",
                        "publish_package",
                        mapper.createObjectNode(),
                        "accepted",
                        new CompositionToolTrace.Decision(FeedbackDestination.ON_WORK, "draft", null, true, null)))
                .isInstanceOfSatisfying(
                        ReviewCompositionContinuation.InputsUnavailableException.class,
                        gone -> assertThat(gone.erased()).isFalse());
    }

    /** A trace whose earlier calls left this many bytes of its budget. */
    private ArrayNode filled(int left) {
        var filled = mapper.createArrayNode();
        var earlier =
                filled.addObject().put("attempt", 0).put("callId", "earlier").put("tool", "check_package");
        int used = filled.toString().length() + "\"outcome\":\"\",".length();
        earlier.put("outcome", "x".repeat((int) JobEvidenceFiles.TRACE_BYTE_BUDGET - used - left));
        return filled;
    }

    @Test
    void shouldReadOnlyTheDecisionsOfItsOwnAttemptWhenAnEarlierAttemptPublished() {
        var job = RuntimeReviewTestData.job();
        tools = (ArrayNode) mapper.readTree("""
            [
              {"attempt":0,"callId":"a","tool":"publish_package","arguments":{},"outcome":"accepted",
               "destination":"PRACTICE_PAGE","draftId":"earlier","published":true},
              {"attempt":1,"callId":"b","tool":"check_package","arguments":{},"outcome":"checked",
               "destination":"PRACTICE_PAGE","draftId":"mine","proposal":{"basisResultIds":[]}},
              {"attempt":1,"callId":"c","tool":"publish_package","arguments":{},"outcome":"refused",
               "destination":"ON_WORK","refusal":"PUBLIC_HISTORY_CHANGED"},
              {"attempt":1,"callId":"d","tool":"check_package","arguments":{},"outcome":"before decisions"}
            ]
            """);
        var identity = new ResultAdmissionService.AdmissionIdentity(job.getId(), 1L, 1, UUID.randomUUID());
        when(admission.ownedJob(identity)).thenReturn(job);

        assertThat(trace.decisions(identity))
                .containsExactly(
                        new CompositionToolTrace.Decision(
                                FeedbackDestination.PRACTICE_PAGE,
                                "mine",
                                mapper.readTree("{\"basisResultIds\":[]}"),
                                false,
                                null),
                        new CompositionToolTrace.Decision(
                                FeedbackDestination.ON_WORK,
                                null,
                                null,
                                false,
                                FeedbackStopReason.PUBLIC_HISTORY_CHANGED));
    }
}
