package de.tum.cit.aet.hephaestus.mentor.context.providers.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopies;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopy;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.SurfaceRemovals;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class DeliveredFeedbackContentSourceTest extends BaseUnitTest {
    private static final HistoryCustody CUSTODY = new HistoryCustody(true, false, List.of(), List.of(), List.of());

    private final SurfaceRemovals removals = mock(SurfaceRemovals.class);
    private final ProblemAnswers answers = mock(ProblemAnswers.class);

    @ParameterizedTest
    @EnumSource(FeedbackResolution.class)
    void shouldShowConfirmedWordsAndAResponseWithoutChangingTheRecordedDeliveryState(FeedbackResolution resolution) {
        var feedback = mock(FeedbackHistoryQuery.class);
        var copies = mock(HistoryCopies.class);
        var entry = mock(FeedbackHistoryEntry.class);
        Instant now = Instant.now();
        when(feedback.forDeveloper(eq(1L), eq(2L), any(), eq(31))).thenReturn(List.of(entry));
        UUID resultId = UUID.randomUUID();
        when(entry.feedbackId()).thenReturn(UUID.randomUUID());
        when(entry.resultIds()).thenReturn(List.of(resultId));
        when(entry.practiceSlugs()).thenReturn(List.of("describe-why"));
        when(entry.state()).thenReturn(FeedbackState.UNCONFIRMED);
        when(entry.destination()).thenReturn(FeedbackDestination.CONVERSATION);
        when(entry.createdAt()).thenReturn(now);
        when(entry.deliveredAt()).thenReturn(now);
        when(entry.body()).thenReturn("Confirmed shown words");
        when(entry.resolution()).thenReturn(resolution);
        var copy = new HistoryCopy(true, List.of(), List.of(), List.of());
        when(entry.custody()).thenReturn(CUSTODY);
        when(copies.of(CUSTODY)).thenReturn(copy);
        when(copies.record(copy)).thenReturn(true);
        var source = new DeliveredFeedbackContentSource(
                feedback, answers, copies, mock(ConversationConsentGate.class), removals, new JsonMapper());
        var payload = source.buildPayload(1L, 2L, true);
        // Hephaestus raises again what the developer addressed, never what they disagreed with.
        boolean words = resolution == FeedbackResolution.ADDRESSED;
        assertThat(payload.path("deliveredFeedback").get(0).has("body")).isEqualTo(words);
        assertThat(payload.toString().contains("Confirmed shown words")).isEqualTo(words);
        assertThat(payload.path("deliveredFeedback").get(0).has("resource")).isEqualTo(!words);
        assertThat(payload.path("deliveredFeedback").get(0).has("bodyTruncated"))
                .isFalse();
        assertThat(payload.path("feedbackStates").get(0).path("state").asString())
                .isEqualTo("UNCONFIRMED");
        assertThat(payload.path("deliveredFeedback")
                        .get(0)
                        .path("developerResponse")
                        .path("resolution")
                        .asString())
                .isEqualTo(resolution.name());
        assertThat(payload.path("deliveredFeedback")
                        .get(0)
                        .path("developerResponse")
                        .size())
                .isEqualTo(1);
        assertThat(payload.path("feedbackStates").get(0).has("developerResponse"))
                .isFalse();
        // The basis is listed once, on the state entry; each result's detail names its review and problems.
        var state = payload.path("feedbackStates").get(0);
        assertThat(state.path("resultIds")).extracting(JsonNode::asString).containsExactly(resultId.toString());
        assertThat(state.path("practiceSlugs")).extracting(JsonNode::asString).containsExactly("describe-why");
        assertThat(state.has("problemIds")).isFalse();
        assertThat(state.has("reviewId")).isFalse();
        assertThat(payload.path("deliveredFeedback").get(0).has("practiceSlugs"))
                .isFalse();
    }

    /** The answer can be on another piece about the same problem: the card, while this piece is the comment. */
    @Test
    void shouldLeaveOutTheWordsAboutAnAnsweredProblemAndKeepThemInTheDetail() {
        var feedback = mock(FeedbackHistoryQuery.class);
        var copies = mock(HistoryCopies.class);
        UUID answeredProblem = UUID.randomUUID();
        UUID openProblem = UUID.randomUUID();
        Instant now = Instant.now();
        var comment =
                delivered(FeedbackDestination.ON_WORK, "Both points", now, null, List.of(answeredProblem, openProblem));
        var other = delivered(FeedbackDestination.ON_WORK, "The open point", now, null, List.of(openProblem));
        when(feedback.forDeveloper(eq(1L), eq(2L), any(), eq(31))).thenReturn(List.of(comment, other));
        when(feedback.find(1L, comment.feedbackId(), 2L)).thenReturn(Optional.of(comment));
        when(answers.answeredNow(1L, 2L, List.of(answeredProblem, openProblem)))
                .thenReturn(Map.of(answeredProblem, FeedbackResolution.DISAGREE));
        var copy = new HistoryCopy(true, List.of(), List.of(), List.of());
        when(copies.of(any())).thenReturn(copy);
        when(copies.record(copy)).thenReturn(true);
        var source = new DeliveredFeedbackContentSource(
                feedback, answers, copies, mock(ConversationConsentGate.class), removals, new JsonMapper());

        var rows = source.buildPayload(1L, 2L, true).path("deliveredFeedback");

        assertThat(rows.get(0).has("body")).isFalse();
        assertThat(rows.get(0).has("developerResponse")).isFalse();
        assertThat(rows.get(0).path("answeredProblemIds"))
                .extracting(JsonNode::asString)
                .containsExactly(answeredProblem.toString());
        assertThat(rows.get(1).path("body").asString()).isEqualTo("The open point");
        assertThat(rows.get(1).has("answeredProblemIds")).isFalse();
        var sources = mock(ConversationContextRequest.Sources.class);
        String detail = rows.get(0).path("resource").asString();
        assertThat(source.read(1L, 2L, detail, sources)
                        .orElseThrow()
                        .path("body")
                        .asString())
                .isEqualTo("Both points");
        source.contribute(
                new ConversationContextRequest(1L, 2L, UUID.randomUUID(), null, Access.FULL, sources), new HashMap<>());
        verify(sources).feedback(comment.feedbackId(), detail);
        verify(sources).feedback(comment.feedbackId(), DeliveredFeedbackContentSource.OUTPUT_KEY);
        verify(sources).feedback(other.feedbackId(), DeliveredFeedbackContentSource.OUTPUT_KEY);
    }

    /** A turn that reads one surface gets no answer words; they can be from an app answer (ADR 0123 decision 4). */
    @Test
    void shouldGiveATurnThatReadsOneSurfaceNoConversationWordsButKeepWordsOnWork() {
        var feedback = mock(FeedbackHistoryQuery.class);
        var copies = mock(HistoryCopies.class);
        Instant now = Instant.now();
        var shown = delivered(FeedbackDestination.CONVERSATION, "Words of an app answer", now);
        var onWork = delivered(FeedbackDestination.ON_WORK, "Words posted on the work", now);
        when(feedback.forDeveloper(eq(1L), eq(2L), any(), eq(31))).thenReturn(List.of(shown, onWork));
        when(feedback.find(1L, shown.feedbackId(), 2L)).thenReturn(Optional.of(shown));
        var copy = new HistoryCopy(true, List.of(), List.of(), List.of());
        when(copies.of(any())).thenReturn(copy);
        when(copies.record(copy)).thenReturn(true);
        var source = new DeliveredFeedbackContentSource(
                feedback, answers, copies, mock(ConversationConsentGate.class), removals, new JsonMapper());
        var oneSurface = ConversationContextRequest.Sources.NONE;
        var appSources = mock(ConversationContextRequest.Sources.class);
        when(appSources.everySurface()).thenReturn(true);

        var payload = source.buildPayload(1L, 2L, oneSurface.everySurface());

        assertThat(payload.path("feedbackStates")).hasSize(2);
        assertThat(payload.path("deliveredFeedback")).hasSize(1);
        assertThat(payload.path("deliveredFeedback").get(0).path("body").asString())
                .isEqualTo("Words posted on the work");
        assertThat(payload.toString()).doesNotContain("Words of an app answer");
        var path = DeliveredFeedbackContentSource.resourceOf(shown.feedbackId());
        assertThat(source.read(1L, 2L, path, oneSurface)
                        .orElseThrow()
                        .path("status")
                        .asString())
                .isEqualTo("NOT_FOUND");
        assertThat(source.read(1L, 2L, path, appSources)
                        .orElseThrow()
                        .path("body")
                        .asString())
                .isEqualTo("Words of an app answer");
    }

    /** An answer from before the removal can repeat Slack data, which nothing uses until its erasure. */
    @Test
    void shouldWithholdConversationWordsFromBeforeTheRemovalOfSlackWhileItsDataWaits() {
        var feedback = mock(FeedbackHistoryQuery.class);
        var copies = mock(HistoryCopies.class);
        Instant removedAt = Instant.now().minusSeconds(60);
        var before = delivered(FeedbackDestination.CONVERSATION, "Words from before", removedAt);
        var running = delivered(
                FeedbackDestination.CONVERSATION,
                "Words that a running turn finished after the removal",
                removedAt.plusSeconds(1),
                removedAt.minusSeconds(1));
        var upgraded =
                delivered(FeedbackDestination.CONVERSATION, "Words of a 0.x receipt", removedAt.minusSeconds(1), null);
        var after = delivered(FeedbackDestination.CONVERSATION, "Words from after", removedAt.plusSeconds(1));
        var onWork = delivered(FeedbackDestination.ON_WORK, "Words posted on the work", removedAt);
        when(feedback.forDeveloper(eq(1L), eq(2L), any(), eq(31)))
                .thenReturn(List.of(before, running, upgraded, after, onWork));
        when(feedback.find(1L, running.feedbackId(), 2L)).thenReturn(Optional.of(running));
        when(removals.removedAt(1L)).thenReturn(Optional.of(removedAt));
        var copy = new HistoryCopy(true, List.of(), List.of(), List.of());
        when(copies.of(any())).thenReturn(copy);
        when(copies.record(copy)).thenReturn(true);
        var source = new DeliveredFeedbackContentSource(
                feedback, answers, copies, mock(ConversationConsentGate.class), removals, new JsonMapper());
        var sources = mock(ConversationContextRequest.Sources.class);
        when(sources.everySurface()).thenReturn(true);

        assertThat(source.buildPayload(1L, 2L, true).path("deliveredFeedback"))
                .extracting(row -> row.path("body").asString())
                .containsExactly("Words from after", "Words posted on the work");
        assertThat(source.read(1L, 2L, DeliveredFeedbackContentSource.resourceOf(running.feedbackId()), sources)
                        .orElseThrow()
                        .path("status")
                        .asString())
                .isEqualTo("NOT_FOUND");
    }

    private static FeedbackHistoryEntry delivered(FeedbackDestination destination, String body, Instant at) {
        return delivered(destination, body, at, destination == FeedbackDestination.CONVERSATION ? at : null);
    }

    private static FeedbackHistoryEntry delivered(
            FeedbackDestination destination, String body, Instant at, @Nullable Instant turnAt) {
        return delivered(destination, body, at, turnAt, List.of());
    }

    private static FeedbackHistoryEntry delivered(
            FeedbackDestination destination, String body, Instant at, @Nullable Instant turnAt, List<UUID> problemIds) {
        return new FeedbackHistoryEntry(
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                2L,
                destination,
                FeedbackState.DELIVERED,
                body,
                at,
                at,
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
                turnAt);
    }

    @Test
    void shouldCutLongDeliveredWordsAndSayHowLongTheyWere() {
        var feedback = mock(FeedbackHistoryQuery.class);
        var copies = mock(HistoryCopies.class);
        var entry = mock(FeedbackHistoryEntry.class);
        Instant now = Instant.now();
        String body = "w".repeat(DeliveredFeedbackContentSource.MAX_BODY_CHARS + 500);
        UUID feedbackId = UUID.randomUUID();
        when(feedback.forDeveloper(eq(1L), eq(2L), any(), eq(31))).thenReturn(List.of(entry));
        when(entry.feedbackId()).thenReturn(feedbackId);
        UUID reviewId = UUID.randomUUID();
        UUID resultId = UUID.randomUUID();
        UUID problemId = UUID.randomUUID();
        when(entry.reviewId()).thenReturn(reviewId);
        when(entry.resultIds()).thenReturn(List.of(resultId));
        when(entry.problemIds()).thenReturn(List.of(problemId));
        when(entry.practiceSlugs()).thenReturn(List.of("describe-why"));
        when(entry.state()).thenReturn(FeedbackState.DELIVERED);
        when(entry.destination()).thenReturn(FeedbackDestination.ON_WORK);
        when(entry.createdAt()).thenReturn(now);
        when(entry.deliveredAt()).thenReturn(now);
        when(entry.body()).thenReturn(body);
        when(entry.resolution()).thenReturn(null);
        var copy = new HistoryCopy(true, List.of(), List.of(), List.of());
        when(entry.custody()).thenReturn(CUSTODY);
        when(copies.of(CUSTODY)).thenReturn(copy);
        when(copies.record(copy)).thenReturn(true);

        when(feedback.find(1L, feedbackId, 2L)).thenReturn(Optional.of(entry));
        var source = new DeliveredFeedbackContentSource(
                feedback, answers, copies, mock(ConversationConsentGate.class), removals, new JsonMapper());

        var row = source.buildPayload(1L, 2L, true).path("deliveredFeedback").get(0);

        assertThat(row.path("body").asString()).hasSize(DeliveredFeedbackContentSource.LISTED_BODY_CHARS);
        assertThat(row.path("bodyTruncated").asBoolean()).isTrue();
        assertThat(row.path("bodyChars").asInt()).isEqualTo(body.length());
        assertThat(row.has("developerResponse")).isFalse();
        String resource = row.path("resource").asString();
        assertThat(resource).isEqualTo(DeliveredFeedbackContentSource.resourceOf(feedbackId));

        var detail = source.read(1L, 2L, resource, ConversationContextRequest.Sources.NONE)
                .orElseThrow();
        assertThat(detail.path("body").asString()).hasSize(DeliveredFeedbackContentSource.MAX_BODY_CHARS);
        assertThat(detail.path("bodyTruncated").asBoolean()).isTrue();
        assertThat(detail.path("bodyChars").asInt()).isEqualTo(body.length());
        assertThat(detail.path("reviewId").asString()).isEqualTo(reviewId.toString());
        assertThat(detail.path("resultIds").get(0).asString()).isEqualTo(resultId.toString());
        assertThat(detail.path("problemIds").get(0).asString()).isEqualTo(problemId.toString());
        assertThat(detail.path("practiceSlugs").get(0).asString()).isEqualTo("describe-why");
        // The account guard is in FeedbackHistoryQuery.find: a piece it does not return is NOT_FOUND here.
        when(feedback.find(1L, feedbackId, 3L)).thenReturn(Optional.empty());
        assertThat(source.read(1L, 3L, resource, ConversationContextRequest.Sources.NONE)
                        .orElseThrow()
                        .path("status")
                        .asString())
                .isEqualTo("NOT_FOUND");
    }

    @Test
    void shouldAnswerNotFoundForAPieceWithoutAReceiptAndNothingForAPathItDoesNotOwn() {
        var feedback = mock(FeedbackHistoryQuery.class);
        var entry = mock(FeedbackHistoryEntry.class);
        UUID feedbackId = UUID.randomUUID();
        when(feedback.find(1L, feedbackId, 2L)).thenReturn(Optional.of(entry));
        when(entry.deliveredAt()).thenReturn(null);
        var source = new DeliveredFeedbackContentSource(
                feedback,
                answers,
                mock(HistoryCopies.class),
                mock(ConversationConsentGate.class),
                removals,
                new JsonMapper());

        assertThat(source.read(
                                1L,
                                2L,
                                DeliveredFeedbackContentSource.resourceOf(feedbackId),
                                ConversationContextRequest.Sources.NONE)
                        .orElseThrow()
                        .path("status")
                        .asString())
                .isEqualTo("NOT_FOUND");
        assertThat(source.read(
                        1L,
                        2L,
                        "inputs/context/results_history/" + UUID.randomUUID() + ".json",
                        ConversationContextRequest.Sources.NONE))
                .isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = FeedbackState.class,
            names = {"READY", "UNCONFIRMED", "FAILED"})
    void shouldKeepPreparedOrFailedFeedbackSeparateFromConfirmedWords(FeedbackState state) {
        var feedback = mock(FeedbackHistoryQuery.class);
        var entry = mock(FeedbackHistoryEntry.class);
        var copies = mock(HistoryCopies.class);
        var resultId = UUID.randomUUID();
        when(feedback.forDeveloper(eq(1L), eq(2L), any(), eq(31))).thenReturn(List.of(entry));
        when(entry.feedbackId()).thenReturn(UUID.randomUUID());
        when(entry.resultIds()).thenReturn(List.of(resultId));
        when(entry.state()).thenReturn(state);
        when(entry.destination()).thenReturn(FeedbackDestination.CONVERSATION);
        when(entry.createdAt()).thenReturn(Instant.now());
        lenient().when(entry.body()).thenReturn("Prepared guidance, not a later assessment.");
        when(entry.deliveredAt()).thenReturn(null);
        lenient().when(entry.resolution()).thenReturn(FeedbackResolution.ADDRESSED);
        // Missing receipt alone refuses the words, even when copying would be authorized.
        var copy = new HistoryCopy(true, List.of(), List.of(), List.of());
        lenient().when(entry.custody()).thenReturn(CUSTODY);
        lenient().when(copies.of(CUSTODY)).thenReturn(copy);
        lenient().when(copies.record(copy)).thenReturn(true);
        var payload = new DeliveredFeedbackContentSource(
                        feedback, answers, copies, mock(ConversationConsentGate.class), removals, new JsonMapper())
                .buildPayload(1L, 2L, true);

        assertThat(payload.path("deliveredFeedback")).isEmpty();
        var row = payload.path("feedbackStates").get(0);
        assertThat(row.path("state").asString()).isEqualTo(state.name());
        assertThat(row.has("reviewId")).isFalse();
        assertThat(row.path("resultIds")).extracting(JsonNode::asString).containsExactly(resultId.toString());
        assertThat(row.has("outcome")).isFalse();
        assertThat(row.has("body")).isFalse();
        assertThat(row.has("developerResponse")).isFalse();
    }

    @ParameterizedTest
    @EnumSource(FeedbackResolution.class)
    void shouldOmitTheResponseWhenTheDeliveredWordsHaveNoCopyAuthority(FeedbackResolution resolution) {
        var feedback = mock(FeedbackHistoryQuery.class);
        var copies = mock(HistoryCopies.class);
        var entry = mock(FeedbackHistoryEntry.class);
        when(feedback.forDeveloper(eq(1L), eq(2L), any(), eq(31))).thenReturn(List.of(entry));
        when(entry.feedbackId()).thenReturn(UUID.randomUUID());
        when(entry.state()).thenReturn(FeedbackState.DELIVERED);
        when(entry.destination()).thenReturn(FeedbackDestination.PRACTICE_PAGE);
        when(entry.createdAt()).thenReturn(Instant.now());
        when(entry.deliveredAt()).thenReturn(Instant.now());
        when(entry.body()).thenReturn("Confirmed words whose copy authority was lost.");
        lenient().when(entry.resolution()).thenReturn(resolution);
        var denied = new HistoryCopy(false, List.of(), List.of(), List.of());
        when(entry.custody()).thenReturn(CUSTODY);
        when(copies.of(CUSTODY)).thenReturn(denied);
        when(copies.record(denied)).thenReturn(false);

        var payload = new DeliveredFeedbackContentSource(
                        feedback, answers, copies, mock(ConversationConsentGate.class), removals, new JsonMapper())
                .buildPayload(1L, 2L, true);

        assertThat(payload.path("deliveredFeedback")).isEmpty();
        assertThat(payload.path("feedbackStates").get(0).has("developerResponse"))
                .isFalse();
    }

    @Test
    void noReceiptOrCopyAuthorityProducesNoDeliveredWords() {
        var feedback = mock(FeedbackHistoryQuery.class);
        var copies = mock(HistoryCopies.class);
        when(feedback.forDeveloper(eq(1L), eq(2L), any(), eq(31))).thenReturn(List.of());
        var source = new DeliveredFeedbackContentSource(
                feedback, answers, copies, mock(ConversationConsentGate.class), removals, new JsonMapper());
        assertThat(source.buildPayload(1L, 2L, true).path("deliveredFeedback").size())
                .isZero();
    }
}
