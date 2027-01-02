package de.tum.cit.aet.hephaestus.mentoring.conversations.review.board;

import static de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardPacketFixtures.check;
import static de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardPacketFixtures.citing;
import static de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardPacketFixtures.named;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentoring.conversations.board.BoardPost;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.SealedReviewReads.PreviousBoardReview;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.SealedReviewReads.SealedBoardCheck;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class BoardFeedbackPacketTest {
    private static final Instant AT = Instant.parse("2026-12-01T09:00:00Z");

    private final ObjectMapper json = new ObjectMapper();
    private final UUID review = UUID.randomUUID();
    private final UUID version = UUID.randomUUID();
    private final SealedBoardCheck current = check(3, CheckOutcome.NOT_MET, "The route has no fallback", version, AT);

    private BoardFeedbackPacket packet(List<SealedBoardCheck> rows, @Nullable PreviousBoardReview previous) {
        return BoardFeedbackPacket.of(json, review, rows, previous).orElseThrow();
    }

    private JsonNode text(BoardFeedbackPacket packet) {
        return json.readTree(packet.text());
    }

    /** The feedback goes with each row that the model read, also with one that the feedback does not cite. */
    @Test
    void shouldRestOnEachRowThatTheModelReadAndCiteOnlyWhatTheAnswerCites() {
        var earlier = check(3, CheckOutcome.NOT_MET, "The route is unclear", UUID.randomUUID(), AT);
        var previous = new PreviousBoardReview(UUID.randomUUID(), List.of(earlier));
        var packet = packet(List.of(current), previous);

        assertThat(text(packet).at("/CAUSE/previousReview").asString())
                .isEqualTo(previous.reviewId().toString());
        assertThat(text(packet).at("/EVIDENCE/0/earlierVersion").asBoolean()).isFalse();
        assertThat(text(packet).at("/EVIDENCE/1/earlierVersion").asBoolean()).isTrue();

        var request = UUID.randomUUID();
        var post = packet.post(
                41,
                70,
                review,
                request,
                new BoardFeedbackReply.Accepted(
                        "Add a route", Set.of(current.check().id())));
        assertThat(post.reviews()).containsExactlyInAnyOrder(review, previous.reviewId());
        assertThat(post.sources())
                .containsExactlyInAnyOrder(
                        new BoardPost.Source(BoardPost.Kind.VERSION, version, false),
                        new BoardPost.Source(BoardPost.Kind.VERSION, earlier.versionId(), false),
                        new BoardPost.Source(
                                BoardPost.Kind.CHECK, current.check().id(), true),
                        new BoardPost.Source(
                                BoardPost.Kind.CHECK, earlier.check().id(), false));
    }

    @Test
    void shouldNameTheChecksThatDoNotFitAndRestOnThem() {
        var rows = LongStream.rangeClosed(1, 40)
                .mapToObj(practice -> named(BoardPacketFixtures.wordy(practice, version, AT), "n".repeat(128)))
                .toList();
        var previous = new PreviousBoardReview(UUID.randomUUID(), rows);
        var packet = packet(rows, previous);
        var cause = text(packet).path("CAUSE");
        int shown = text(packet).path("EVIDENCE").size();

        assertThat(shown).isPositive().isLessThan(rows.size() - BoardFeedbackPacket.NOT_SHOWN);
        assertThat(packet.citable()).hasSize(shown);
        assertThat(packet.checks()).hasSize(rows.size());
        assertThat(cause.path("notShown")).hasSize(BoardFeedbackPacket.NOT_SHOWN);
        assertThat(cause.at("/notShown/0/practiceName").asString()).hasSize(BoardFeedbackPacket.NOT_SHOWN_NAME);
        assertThat(cause.path("moreNotShown").asInt()).isEqualTo(rows.size() - shown - BoardFeedbackPacket.NOT_SHOWN);
        assertThat(cause.has("previousReview")).isFalse();
        assertThat(packet.reviews()).containsExactly(review);
    }

    @Test
    void shouldGiveNothingWhenNotOneCheckOfTheReviewFits() {
        var huge = BoardPacketFixtures.wordy(3, version, AT, "e".repeat(20_000));
        assertThat(BoardFeedbackPacket.of(
                        json, review, List.of(huge), new PreviousBoardReview(UUID.randomUUID(), List.of(current))))
                .isEmpty();
    }

    /** One word that grades refuses the whole answer, so the packet offers none in a quote or in a name. */
    @Test
    void shouldQuoteAFewPlacesAndNoWordThatTheCheckRefuses() {
        var cut = "w".repeat(BoardFeedbackPacket.PLACE_QUOTE - 5) + " rankle";
        var problem = citing(
                named(current, "Rank your risks"),
                "Owner: Alice",
                "Score per lead",
                "Owner: Alice",
                cut,
                "a",
                "b",
                "c");
        var met = citing(check(4, CheckOutcome.MET, "The cost is named", version, AT), "q".repeat(500));
        var evidence = text(packet(List.of(problem, met), null)).path("EVIDENCE");

        assertThat(evidence.at("/0/problems/0/places").valueStream().map(JsonNode::asString))
                .containsExactly("Owner: Alice", "a", "b");
        assertThat(evidence.path(0).path("practice").asLong()).isEqualTo(3);
        assertThat(evidence.path(0).has("practiceName")).isFalse();
        assertThat(evidence.at("/1/places/0").asString()).hasSize(BoardFeedbackPacket.PLACE_QUOTE);
    }

    @Test
    void shouldCutATextWithoutSplittingACharacter() {
        assertThat(BoardFeedbackPacket.shortened("ab😀😀", 3)).isEqualTo("ab😀");
    }
}
