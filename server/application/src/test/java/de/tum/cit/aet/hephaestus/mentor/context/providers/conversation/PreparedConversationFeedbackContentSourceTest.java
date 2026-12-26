package de.tum.cit.aet.hephaestus.mentor.context.providers.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopies;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopy;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryEntry;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.ProblemAnswers;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Access;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PreparedConversationFeedbackContentSourceTest extends BaseUnitTest {
    private static final HistoryCustody CUSTODY = new HistoryCustody(true, false, List.of(), List.of(), List.of());

    private final ProblemAnswers answers = mock(ProblemAnswers.class);

    /** The answer can be on the practice-page card, while the piece about the same problem still waits. */
    @Test
    void shouldNeitherListNorCountAPieceAboutAnAnsweredProblem() {
        var query = mock(FeedbackHistoryQuery.class);
        var copies = mock(HistoryCopies.class);
        UUID answered = UUID.randomUUID();
        UUID open = UUID.randomUUID();
        var setAside = ready("The answered point", List.of(answered));
        var waiting = ready("The open point", List.of(open));
        when(query.privateForDeveloper(eq(1L), eq(5L), any(), eq(12))).thenReturn(List.of(setAside, waiting));
        when(answers.answeredNow(1L, 5L, List.of(answered, open)))
                .thenReturn(Map.of(answered, FeedbackResolution.DISAGREE));
        var custody = new HistoryCopy(true, List.of(), List.of(), List.of());
        when(copies.of(CUSTODY)).thenReturn(custody);
        when(copies.record(custody)).thenReturn(true);
        var mapper = new JsonMapper();
        var files = new LinkedHashMap<String, byte[]>();
        new PreparedConversationFeedbackContentSource(
                        query, answers, copies, mock(ConversationConsentGate.class), mapper)
                .contribute(
                        new ConversationContextRequest(
                                1, 5, UUID.randomUUID(), null, Access.FULL, ConversationContextRequest.Sources.NONE),
                        files);

        var document = mapper.readTree(files.get(PreparedConversationFeedbackContentSource.OUTPUT_KEY));

        assertThat(document.path("waiting").asInt()).isEqualTo(1);
        assertThat(document.path("preparedConversationFeedback"))
                .extracting(row -> row.path("body").asString())
                .containsExactly("The open point");
    }

    private static FeedbackHistoryEntry ready(String body, List<UUID> problemIds) {
        return new FeedbackHistoryEntry(
                UUID.randomUUID(),
                UUID.randomUUID(),
                2L,
                5,
                FeedbackDestination.CONVERSATION,
                FeedbackState.READY,
                body,
                Instant.EPOCH,
                null,
                List.of(),
                problemIds,
                List.of(),
                null,
                null,
                List.of(),
                List.of(),
                List.of(),
                null,
                true,
                null,
                true,
                true,
                null);
    }

    @Test
    void shouldStageUnboundAndOwnConversationBriefsAndExcludeAnotherConversationsCopy() {
        var query = mock(FeedbackHistoryQuery.class);
        var copies = mock(HistoryCopies.class);
        var thread = UUID.randomUUID();
        UUID eligibleId = UUID.randomUUID();
        var eligible = new FeedbackHistoryEntry(
                eligibleId,
                UUID.randomUUID(),
                2L,
                5,
                FeedbackDestination.CONVERSATION,
                FeedbackState.READY,
                "Prepared brief",
                Instant.EPOCH,
                null,
                List.of(),
                List.of(),
                List.of(),
                null,
                null,
                List.of(),
                List.of(),
                List.of(),
                null,
                true,
                null,
                true,
                true,
                null);
        var bound = new FeedbackHistoryEntry(
                UUID.randomUUID(),
                UUID.randomUUID(),
                2L,
                5,
                FeedbackDestination.CONVERSATION,
                FeedbackState.READY,
                "Other thread",
                Instant.EPOCH,
                null,
                List.of(),
                List.of(),
                List.of(),
                null,
                null,
                List.of(),
                List.of(),
                List.of(),
                UUID.randomUUID(),
                true,
                null,
                true,
                true,
                null);
        UUID sameThreadId = UUID.randomUUID();
        var sameThread = new FeedbackHistoryEntry(
                sameThreadId,
                UUID.randomUUID(),
                2L,
                5,
                FeedbackDestination.CONVERSATION,
                FeedbackState.READY,
                "This thread",
                Instant.EPOCH,
                null,
                List.of(UUID.randomUUID()),
                List.of(),
                List.of("describe-why"),
                null,
                null,
                List.of(),
                List.of(),
                List.of(),
                thread,
                true,
                null,
                true,
                true,
                null);
        var custody = new HistoryCopy(true, List.of(), List.of(), List.of());
        when(query.privateForDeveloper(eq(1L), eq(5L), any(), eq(12))).thenReturn(List.of(eligible, bound, sameThread));
        when(copies.of(eligible.custody())).thenReturn(custody);
        when(copies.of(sameThread.custody())).thenReturn(custody);
        when(copies.record(custody)).thenReturn(true);
        var mapper = new JsonMapper();
        var files = new LinkedHashMap<String, byte[]>();
        new PreparedConversationFeedbackContentSource(
                        query, answers, copies, mock(ConversationConsentGate.class), mapper)
                .contribute(
                        new ConversationContextRequest(
                                1, 5, thread, null, Access.FULL, ConversationContextRequest.Sources.NONE),
                        files);
        var document = mapper.readTree(files.get(PreparedConversationFeedbackContentSource.OUTPUT_KEY));
        var rows = document.path("preparedConversationFeedback");
        assertThat(rows).hasSize(2);
        assertThat(document.path("waiting").asInt()).isEqualTo(2);
        assertThat(rows.get(0).path("feedbackId").asString()).isEqualTo(eligibleId.toString());
        assertThat(rows.get(1).path("feedbackId").asString())
                .as("a copy bound to the turn's own conversation conversation stays listed")
                .isEqualTo(sameThreadId.toString());
        assertThat(rows.get(1).path("resultIds")).hasSize(1);
        assertThat(rows.get(1).path("practiceSlugs").get(0).asString()).isEqualTo("describe-why");
    }

    @Test
    void shouldListThreePiecesAndCountEveryPieceThatWaits() {
        var query = mock(FeedbackHistoryQuery.class);
        var copies = mock(HistoryCopies.class);
        var custody = new HistoryCopy(true, List.of(), List.of(), List.of());
        List<FeedbackHistoryEntry> waiting = new ArrayList<>();
        for (int piece = 0; piece < 4; piece++) {
            var entry = new FeedbackHistoryEntry(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    2L,
                    5,
                    FeedbackDestination.CONVERSATION,
                    FeedbackState.READY,
                    "Brief " + piece,
                    Instant.EPOCH,
                    null,
                    List.of(),
                    List.of(),
                    List.of("describe-why"),
                    null,
                    null,
                    List.of(),
                    List.of(),
                    List.of(),
                    null,
                    true,
                    null,
                    true,
                    true,
                    null);
            waiting.add(entry);
            when(copies.of(entry.custody())).thenReturn(custody);
        }
        when(query.privateForDeveloper(eq(1L), eq(5L), any(), eq(12))).thenReturn(waiting);
        when(copies.record(custody)).thenReturn(true);
        var mapper = new JsonMapper();
        var files = new LinkedHashMap<String, byte[]>();
        var sources = mock(ConversationContextRequest.Sources.class);
        new PreparedConversationFeedbackContentSource(
                        query, answers, copies, mock(ConversationConsentGate.class), mapper)
                .contribute(new ConversationContextRequest(1, 5, UUID.randomUUID(), null, Access.FULL, sources), files);
        var document = mapper.readTree(files.get(PreparedConversationFeedbackContentSource.OUTPUT_KEY));
        assertThat(document.path("preparedConversationFeedback")).hasSize(3);
        assertThat(document.path("waiting").asInt()).isEqualTo(4);
        for (var listed : waiting.subList(0, 3))
            verify(sources).feedback(listed.feedbackId(), PreparedConversationFeedbackContentSource.OUTPUT_KEY);
        verifyNoMoreInteractions(sources);
    }

    @Test
    void shouldStageNoWordsWithoutCompleteRetainedCopyAuthority() {
        var query = mock(FeedbackHistoryQuery.class);
        var copies = mock(HistoryCopies.class);
        var entry = mock(FeedbackHistoryEntry.class);
        when(query.privateForDeveloper(eq(1L), eq(5L), any(), eq(12))).thenReturn(List.of(entry));
        when(entry.destination()).thenReturn(FeedbackDestination.CONVERSATION);
        when(entry.state()).thenReturn(FeedbackState.READY);
        when(entry.body()).thenReturn("Private brief");
        var incomplete = new HistoryCopy(false, List.of(), List.of(), List.of());
        when(entry.custody()).thenReturn(CUSTODY);
        when(copies.of(CUSTODY)).thenReturn(incomplete);
        when(copies.record(incomplete)).thenReturn(false);
        var mapper = new JsonMapper();
        var files = new LinkedHashMap<String, byte[]>();
        new PreparedConversationFeedbackContentSource(
                        query, answers, copies, mock(ConversationConsentGate.class), mapper)
                .contribute(
                        new ConversationContextRequest(
                                1, 5, UUID.randomUUID(), null, Access.FULL, ConversationContextRequest.Sources.NONE),
                        files);
        assertThat(mapper.readTree(files.get(PreparedConversationFeedbackContentSource.OUTPUT_KEY))
                        .path("preparedConversationFeedback"))
                .isEmpty();
    }
}
