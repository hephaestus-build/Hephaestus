package de.tum.cit.aet.hephaestus.mentor.review.team;

import static de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.citing;
import static de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.named;
import static de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.result;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealPacket.Input;
import de.tum.cit.aet.hephaestus.mentor.review.team.TeamSealPacket.Source;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.PreviousTeamReview;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.SealedTeamResult;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The seal post's packet and its basis (RV3 V24, V35, V70; 0a). */
@Tag("unit")
class TeamSealPacketTest {
    private static final long WORKSPACE = 41;
    private static final UUID TEAM = UUID.fromString("3f6b2a52-0d8e-4c1f-9b55-6a0e8a8f1c01");
    private static final Instant START = Instant.parse("2026-12-01T09:00:00Z");

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID review = UUID.randomUUID();
    private final UUID v2 = UUID.randomUUID();
    private final Instant sealed = START.plus(Duration.ofDays(2));

    @Test
    void shouldReadTheCurrentReviewAndLetThePostCiteOnlyItsResults() {
        var notMet = result(3, ResultOutcome.NOT_MET, "The route has no fallback", v2, sealed);
        var met = result(4, ResultOutcome.MET, "The labels are clear", v2, sealed.plusSeconds(5));

        var packet = TeamSealPacket.of(mapper, input(List.of(notMet, met), null));

        assertThat(packet.sources())
                .extracting(Source::kind)
                .containsExactly(
                        BasisKind.REVIEW, BasisKind.VERSION, BasisKind.RESULT, BasisKind.PROBLEM, BasisKind.RESULT);
        assertThat(packet.sources()).extracting(Source::ordinal).containsExactly(0, 1, 2, 3, 4);
        assertThat(packet.idsOf(BasisKind.VERSION)).containsExactly(v2);
        assertThat(packet.citable())
                .containsExactlyInAnyOrder(notMet.result().id(), met.result().id());
        assertThat(packet.sources())
                .filteredOn(source -> source.id().equals(met.result().id()))
                .singleElement()
                .extracting(Source::at)
                .isEqualTo(met.recordedAt());
    }

    @Test
    void shouldAssembleAsAReviewPacketWithTheSealAsItsOnePinnedItem() {
        var notMet = result(3, ResultOutcome.NOT_MET, "The route has no fallback", v2, sealed);
        var previous = previous(result(3, ResultOutcome.NOT_MET, "The route is unclear", UUID.randomUUID(), START));

        var packet = TeamSealPacket.of(mapper, input(List.of(notMet), previous));
        var assembled = ContextPacket.assemble(mapper, packet.items(), 16_000, String::length);

        assertThat(assembled).isInstanceOfSatisfying(ContextPacket.Ready.class, ready -> {
            var json = mapper.readTree(ready.payload());
            assertThat(json.path("CAUSE").size()).isEqualTo(1);
            assertThat(json.path("INPUT").size()).isZero();
            assertThat(json.path("EVIDENCE").size()).isEqualTo(2);
            assertThat(json.path("CAUSE").path(0).path("source").path("scope").asString())
                    .isEqualTo("team:" + WORKSPACE + ":" + TEAM);
        });
        assertThat(packet.items())
                .filteredOn(ContextPacket.Item::pinned)
                .extracting(item -> item.ref().id())
                .containsExactly(review.toString());
    }

    /** Ending the earlier version redacts feedback that rests on it. */
    @Test
    void shouldRestOnThePreviousReviewItsVersionAndItsRows() {
        UUID v1 = UUID.randomUUID();
        var earlier = result(3, ResultOutcome.NOT_MET, "The route is unclear", v1, START.plusSeconds(30));
        var previous = new PreviousTeamReview(UUID.randomUUID(), START.plusSeconds(10), List.of(earlier));

        var now = current();
        var packet = TeamSealPacket.of(mapper, input(List.of(now), previous));

        assertThat(packet.idsOf(BasisKind.REVIEW)).containsExactly(review, previous.reviewId());
        assertThat(packet.idsOf(BasisKind.VERSION)).containsExactly(v2, v1);
        assertThat(packet.idsOf(BasisKind.RESULT))
                .containsExactly(now.result().id(), earlier.result().id());
        assertThat(packet.idsOf(BasisKind.PROBLEM))
                .containsExactly(
                        now.result().problems().getFirst().id(),
                        earlier.result().problems().getFirst().id());
        assertThat(packet.citable()).contains(earlier.result().id());
        assertThat(packet.results())
                .extracting(TeamSealPacket.ReadResult::id, TeamSealPacket.ReadResult::earlier)
                .containsExactly(
                        tuple(now.result().id(), false), tuple(earlier.result().id(), true));
    }

    /** The basis and the post rest only on what reached the call: an item the budget dropped is not read. */
    @Test
    void shouldReadOnlyWhatTheAssemblyKept() {
        UUID v1 = UUID.randomUUID();
        var earlier = result(3, ResultOutcome.NOT_MET, "The route is unclear", v1, START.plusSeconds(30));
        var previous = new PreviousTeamReview(UUID.randomUUID(), START.plusSeconds(10), List.of(earlier));
        var now = current();
        var packet = TeamSealPacket.of(mapper, input(List.of(now), previous));
        var dropped = Set.of(earlier.result().id().toString());
        var ready = new ContextPacket.Ready(
                "{}",
                packet.items().stream()
                        .map(ContextPacket.Item::ref)
                        .filter(ref -> !dropped.contains(ref.id()))
                        .toList());

        var read = packet.read(ready);

        // Opus 2: the earlier review goes with its results and their version, which the store requires beside it.
        assertThat(read.idsOf(BasisKind.REVIEW)).containsExactly(review);
        assertThat(read.idsOf(BasisKind.RESULT)).containsExactly(now.result().id());
        assertThat(read.idsOf(BasisKind.VERSION)).containsExactly(v2);
        assertThat(read.idsOf(BasisKind.PROBLEM))
                .containsExactly(now.result().problems().getFirst().id());
        assertThat(read.idsOf(BasisKind.DECISION)).isEmpty();
        assertThat(read.citable()).containsExactly(now.result().id());
        assertThat(read.idsOf(BasisKind.ADVICE)).isEmpty();
    }

    /** A later review can reuse an earlier result: the one source stays the current review's. */
    @Test
    void shouldReadAResultThatBothReviewsHoldOnceAsTheCurrentReviews() {
        var shared = result(3, ResultOutcome.NOT_MET, "The route has no fallback", v2, sealed);
        var previous = new PreviousTeamReview(UUID.randomUUID(), START, List.of(shared));

        var packet = TeamSealPacket.of(mapper, input(List.of(shared), previous));

        assertThat(packet.sources())
                .filteredOn(source -> source.id().equals(shared.result().id()))
                .hasSize(1);
        assertThat(packet.items())
                .filteredOn(item -> item.ref().id().equals(shared.result().id().toString()))
                .hasSize(1);
        assertThat(packet.results())
                .singleElement()
                .satisfies(read -> assertThat(read.earlier()).isFalse());
    }

    /**
     * Must include (12-08): a review too large for the budget posts what fits. The cause names what was left out, and
     * the post rests on it too, so a redaction of a left-out observation still reaches the post. It is not citable.
     */
    @Test
    void shouldNameTheObservationsThatDoNotFitAndRestOnThem() {
        var rows = new ArrayList<SealedTeamResult>();
        for (int practice = 1; practice <= 14; practice++) rows.add(TeamPacketFixtures.wordy(practice, v2, sealed));

        var fit = TeamSealPacket.fit(mapper, input(rows, null));

        assertThat(fit).isInstanceOfSatisfying(TeamSealPacket.Fitted.class, fitted -> {
            var shown = fitted.packet().citable();
            assertThat(shown).isNotEmpty().hasSizeLessThan(rows.size());
            var notShown = rows.stream()
                    .map(row -> row.result().id())
                    .filter(id -> !shown.contains(id))
                    .toList();
            assertThat(fitted.packet().idsOf(BasisKind.RESULT))
                    .as("the post rests on every observation of the review, shown or named")
                    .containsExactlyInAnyOrderElementsOf(
                            rows.stream().map(row -> row.result().id()).toList());
            var cause = mapper.readTree(fitted.ready().payload())
                    .path("CAUSE")
                    .path(0)
                    .path("text")
                    .asString();
            var named = mapper.readTree(cause);
            int listed = named.path("notShown").size();
            assertThat(listed).isPositive().isLessThanOrEqualTo(TeamSealPacket.MAX_NOT_SHOWN);
            assertThat(listed + named.path("moreNotShown").asInt()).isEqualTo(notShown.size());
            assertThat(named.path("notShown").path(0).path("summary").asString())
                    .hasSizeLessThanOrEqualTo(TeamSealPacket.NOT_SHOWN_SUMMARY);
        });
    }

    /** A summary is cut by code points, so a character outside the basic plane is never split in two. */
    @Test
    void shouldCutALeftOutSummaryWithoutSplittingACharacter() {
        var summary = "s".repeat(TeamSealPacket.NOT_SHOWN_SUMMARY - 1) + "😀😀";

        var shortened = TeamSealPacket.shortened(summary, TeamSealPacket.NOT_SHOWN_SUMMARY);

        assertThat(shortened).isEqualTo("s".repeat(TeamSealPacket.NOT_SHOWN_SUMMARY - 1) + "😀");
        assertThat(shortened.codePointCount(0, shortened.length())).isEqualTo(TeamSealPacket.NOT_SHOWN_SUMMARY);
    }

    /** The message quotes the work, so the packet holds the cited lines as the capture of a board writes them. */
    @Test
    void shouldQuoteThePlacesOfAProblemAndOfAnObservationWithoutOne() {
        var connector = "Connector “returns cup to” from “Kiosk staff refill cups” to “Deposit machine”";
        var notMet = citing(
                current(),
                "Sticky note: Kiosk staff refill cups",
                "Sticky note: Kiosk staff refill cups",
                "Wider impact × Use: (empty)");
        var met = citing(result(4, ResultOutcome.MET, "The cost is named", v2, sealed), connector);

        var packet = TeamSealPacket.of(mapper, input(List.of(notMet, met), null, List.of()));

        assertThat(quoted(packet, notMet, "/problems/0/places"))
                .containsExactly("Sticky note: Kiosk staff refill cups", "Wider impact × Use: (empty)");
        assertThat(quoted(packet, met, "/places")).containsExactly(connector);
    }

    /** One such word in the message refuses the whole message, so the packet does not offer it for a quote. */
    @Test
    void shouldLeaveOutAPlaceThatTheReplyCheckWouldRefuse() {
        var cutToAGrade = "w".repeat(TeamSealPacket.PLACE_QUOTE - 5) + " rankle";
        var row = citing(current(), "Owner: Alice", "Score per lead", "ask alice42", cutToAGrade, "fewer calls");
        var names = new TeamSealReply.MemberNames(Set.of("Alice Smith"), Set.of("alice42"));

        var packet = TeamSealPacket.of(
                mapper,
                new Input(WORKSPACE, TEAM, review, sealed, List.of(row), null, List.of(), Set.of(), List.of(), names));

        assertThat(quoted(packet, row, "/problems/0/places")).containsExactly("fewer calls");
    }

    /** The model writes the name; a change of the guidance needs the number, so both stand beside each other. */
    @Test
    void shouldNameThePracticeOfAnObservationBesideItsNumber() {
        var row = named(current(), "Plan a fallback");

        var packet = TeamSealPacket.of(mapper, input(List.of(row), null, List.of()));

        var observation = observation(packet, row);
        assertThat(observation.path("practice").asLong()).isEqualTo(3);
        assertThat(observation.path("practiceName").asString()).isEqualTo("Plan a fallback");
    }

    /** A practice may be named after a word that the reply check refuses in a message about a team. */
    @Test
    void shouldLeaveOutAPracticeNameThatTheReplyCheckWouldRefuse() {
        var row = named(current(), "Rank your risks");

        var packet = TeamSealPacket.of(mapper, input(List.of(row), null, List.of()));

        var observation = observation(packet, row);
        assertThat(observation.path("practice").asLong()).isEqualTo(3);
        assertThat(observation.has("practiceName")).isFalse();
    }

    /** The cause is pinned: if it outgrows its section, the team gets no message at all. */
    @Test
    void shouldFitACauseThatNamesTheMostLeftOutObservationsWithTheLongestPracticeNames() {
        var rows = new ArrayList<SealedTeamResult>();
        for (int practice = 1; practice <= 30; practice++) {
            rows.add(named(TeamPacketFixtures.wordy(practice, v2, sealed), "n".repeat(128)));
        }

        var fit = TeamSealPacket.fit(mapper, input(rows, null, List.of()), List.of());

        assertThat(fit).isInstanceOfSatisfying(TeamSealPacket.Fitted.class, fitted -> {
            var cause = mapper.readTree(mapper.readTree(fitted.ready().payload())
                    .path("CAUSE")
                    .path(0)
                    .path("text")
                    .asString());
            assertThat(cause.path("notShown").valueStream())
                    .hasSize(TeamSealPacket.MAX_NOT_SHOWN)
                    .allSatisfy(each -> assertThat(each.path("practiceName").asString())
                            .isEqualTo("n".repeat(TeamSealPacket.NOT_SHOWN_NAME)));
        });
    }

    /** A board can hold very long notes; quoting them must not push observations out of the packet. */
    @Test
    void shouldLimitThePlacesSoThatLongQuotesKeepTheObservations() {
        var rows = new ArrayList<SealedTeamResult>();
        for (int practice = 1; practice <= 5; practice++) {
            var quotes = new String[20];
            for (int i = 0; i < quotes.length; i++) quotes[i] = i % 10 + "q".repeat(5_000);
            rows.add(citing(TeamPacketFixtures.wordy(practice, v2, sealed), quotes));
        }

        var fit = TeamSealPacket.fit(mapper, input(rows, null, List.of()), List.of());

        assertThat(fit).isInstanceOfSatisfying(TeamSealPacket.Fitted.class, fitted -> {
            assertThat(fitted.packet().citable()).hasSize(rows.size());
            assertThat(quoted(fitted.packet(), rows.getFirst(), "/problems/0/places"))
                    .hasSize(TeamSealPacket.MAX_PLACES)
                    .allSatisfy(quote -> assertThat(quote).hasSize(TeamSealPacket.PLACE_QUOTE));
        });
    }

    /** Must include (12-08): when not one of the review's own observations fits, the post has nothing to rest on. */
    @Test
    void shouldBeTooLargeWhenNotOneObservationFits() {
        var huge = TeamPacketFixtures.wordy(3, v2, sealed, "e".repeat(20_000));

        assertThat(TeamSealPacket.fit(mapper, input(List.of(huge), null))).isInstanceOf(TeamSealPacket.TooLarge.class);
    }

    /** Opus 1: a review of real size fits its pinned evidence, counted in tokens, not characters. */
    @Test
    void shouldAssembleAReviewOfTwoRealSizedResults() {
        var first = TeamPacketFixtures.wordy(3, v2, sealed);
        var second = TeamPacketFixtures.wordy(4, v2, sealed);
        var packet = TeamSealPacket.of(mapper, new Input(WORKSPACE, TEAM, review, sealed, List.of(first, second), null, new TeamSealReply.MemberNames(Set.of(), Set.of())));

        assertThat(ContextPacket.assemble(
                        mapper, packet.items(), ContextPacket.MAX_TOKENS, ContextPacket::estimatedTokens))
                .isInstanceOfSatisfying(
                        ContextPacket.Ready.class,
                        ready -> assertThat(ready.refs())
                                .extracting(ref -> UUID.fromString(ref.id()))
                                .contains(first.result().id(), second.result().id()));
        assertThat(ContextPacket.assemble(mapper, packet.items(), ContextPacket.MAX_TOKENS, String::length))
                .as("the same packet counted in characters drops a result, which is the budget the read used to apply")
                .isInstanceOfSatisfying(
                        ContextPacket.Ready.class,
                        ready -> assertThat(ready.refs())
                                .extracting(ref -> UUID.fromString(ref.id()))
                                .doesNotContain(second.result().id()));
    }

    /** The places that the packet quotes at {@code path} of the row's item. */
    private List<String> quoted(TeamSealPacket packet, SealedTeamResult row, String path) {
        return observation(packet, row)
                .at(path)
                .valueStream()
                .map(JsonNode::asString)
                .toList();
    }

    private JsonNode observation(TeamSealPacket packet, SealedTeamResult row) {
        var item = packet.items().stream()
                .filter(each -> each.ref().id().equals(row.result().id().toString()))
                .findFirst()
                .orElseThrow();
        return mapper.readTree(item.text());
    }

    private SealedTeamResult current() {
        return result(3, ResultOutcome.NOT_MET, "The route has no fallback", v2, sealed);
    }

    private static PreviousTeamReview previous(SealedTeamResult row) {
        return new PreviousTeamReview(UUID.randomUUID(), row.recordedAt(), List.of(row));
    }

    private Input input(List<SealedTeamResult> results, @Nullable PreviousTeamReview previous) {
        return new Input(WORKSPACE, TEAM, review, sealed, results, previous, new TeamSealReply.MemberNames(Set.of(), Set.of()));
    }
}
