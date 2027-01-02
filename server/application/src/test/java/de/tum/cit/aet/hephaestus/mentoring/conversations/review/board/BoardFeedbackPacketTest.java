package de.tum.cit.aet.hephaestus.mentoring.conversations.review.board;

import static de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardPacketFixtures.problem;
import static de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardPacketFixtures.strength;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentoring.conversations.board.BoardPost;
import de.tum.cit.aet.hephaestus.mentoring.conversations.review.board.BoardFeedbackPacket.Previous;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.BoardFindings.Found;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class BoardFeedbackPacketTest {
    private final ObjectMapper json = new ObjectMapper();
    private final UUID review = UUID.randomUUID();
    private final UUID version = UUID.randomUUID();
    private final Found current = problem("The route has no fallback", version);

    private BoardFeedbackPacket packet(List<Found> findings, @Nullable Previous previous) {
        return BoardFeedbackPacket.of(json, review, findings, previous).orElseThrow();
    }

    private JsonNode text(BoardFeedbackPacket packet) {
        return json.readTree(packet.text());
    }

    /** The feedback goes with each Finding that the model read, also with one that the feedback does not cite. */
    @Test
    void shouldRestOnEachFindingThatTheModelReadAndCiteOnlyWhatTheAnswerCites() {
        var earlier = problem("The route is unclear", UUID.randomUUID());
        var previous = new Previous(UUID.randomUUID(), List.of(earlier));
        var packet = packet(List.of(current), previous);

        assertThat(text(packet).at("/CAUSE/previousReview").asString())
                .isEqualTo(previous.review().toString());
        assertThat(text(packet).at("/EVIDENCE/0/earlierVersion").asBoolean()).isFalse();
        assertThat(text(packet).at("/EVIDENCE/1/earlierVersion").asBoolean()).isTrue();

        var post = packet.post(
                41,
                70,
                review,
                UUID.randomUUID(),
                new BoardFeedbackReply.Accepted("Add a route", Set.of(current.versionId())));
        assertThat(post.reviews()).containsExactlyInAnyOrder(review, previous.review());
        assertThat(post.sources())
                .containsExactlyInAnyOrder(
                        new BoardPost.Source(BoardPost.Kind.BOARD_VERSION, version, false),
                        new BoardPost.Source(BoardPost.Kind.BOARD_VERSION, earlier.boardVersion(), false),
                        new BoardPost.Source(BoardPost.Kind.FINDING, current.versionId(), true),
                        new BoardPost.Source(BoardPost.Kind.FINDING, earlier.versionId(), false));
    }

    @Test
    void shouldNameTheFindingsThatDoNotFitAndRestOnThem() {
        var findings = IntStream.range(0, 60)
                .mapToObj(each -> problem("s".repeat(200), "e".repeat(400), version))
                .toList();
        var packet = packet(findings, new Previous(UUID.randomUUID(), List.of(problem("e".repeat(900), version))));
        var cause = text(packet).path("CAUSE");
        int shown = text(packet).path("EVIDENCE").size();

        assertThat(shown).isPositive().isLessThan(findings.size() - BoardFeedbackPacket.NOT_SHOWN);
        assertThat(packet.citable()).hasSize(shown);
        assertThat(packet.findings()).hasSize(findings.size());
        assertThat(cause.path("notShown")).hasSize(BoardFeedbackPacket.NOT_SHOWN);
        assertThat(cause.at("/notShown/0/statement").asString()).hasSize(BoardFeedbackPacket.NOT_SHOWN_STATEMENT);
        assertThat(cause.path("moreNotShown").asInt())
                .isEqualTo(findings.size() - shown - BoardFeedbackPacket.NOT_SHOWN);
        assertThat(cause.has("previousReview")).isFalse();
        assertThat(packet.reviews()).containsExactly(review);
    }

    @Test
    void shouldGiveNothingWhenNotOneFindingOfTheReviewFits() {
        var huge = problem("Too long", "e".repeat(20_000), version);
        assertThat(BoardFeedbackPacket.of(
                        json, review, List.of(huge), new Previous(UUID.randomUUID(), List.of(current))))
                .isEmpty();
    }

    /** One word that grades refuses the whole answer, so the packet offers none in a quote. */
    @Test
    void shouldQuoteAFewPlacesAndNoWordThatTheCheckRefuses() {
        var cut = "w".repeat(BoardFeedbackPacket.PLACE_QUOTE - 5) + " rankle";
        var missing = problem(
                "Nobody owns a risk", version, "Owner: Alice", "Score per lead", "Owner: Alice", cut, "a", "b", "c");
        var good = strength("The cost is named", version, "q".repeat(500));
        var evidence = text(packet(List.of(missing, good), null)).path("EVIDENCE");

        assertThat(evidence.at("/0/places").valueStream().map(JsonNode::asString))
                .containsExactly("Owner: Alice", "a", "b");
        assertThat(evidence.at("/0/kind").asString()).isEqualTo("PROBLEM");
        assertThat(evidence.at("/1/kind").asString()).isEqualTo("STRENGTH");
        assertThat(evidence.at("/1/places/0").asString()).hasSize(BoardFeedbackPacket.PLACE_QUOTE);
    }

    @Test
    void shouldCutATextWithoutSplittingACharacter() {
        assertThat(BoardFeedbackPacket.shortened("ab😀😀", 3)).isEqualTo("ab😀");
    }
}
