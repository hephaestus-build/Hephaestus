package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer.EndReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer.WaitReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

@Tag("unit")
class MaySpeakTest {
    private static final ServingAnswer GO = new ServingAnswer.Go(Set.of(DataHandlingTier.values()));

    /** A fact that can cost a read. */
    private enum Late {
        WORKSPACE_OFF,
        PERSON_REMOVED,
        WORK,
        VERSION,
        TAKES_COMMENTS,
        RESTORE_HOLD
    }

    /** Facts in the order of the refusals, each with its reason. The cases that are not here have their own tests. */
    private enum Stop {
        REVIEW_CANCELLED(FeedbackStopReason.REVIEW_CANCELLED),
        BACKFILL(FeedbackStopReason.BACKFILL_QUIET),
        WORKSPACE_OFF(FeedbackStopReason.WORKSPACE_DISABLED, Late.WORKSPACE_OFF),
        SHARED_OFF_SINCE_REVIEW(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED),
        OUT_OF_SCOPE(FeedbackStopReason.OUTSIDE_CURRENT_SCOPE),
        PERSON_REMOVED(FeedbackStopReason.PERSON_SUPPRESSED, Late.PERSON_REMOVED),
        PERSON_BLOCKED(FeedbackStopReason.RECIPIENT_UNAVAILABLE),
        COMMENTS_OFF(FeedbackStopReason.DELIVERY_OFF),
        WORK_UNREADABLE(FeedbackStopReason.CONSENT_WITHHELD, Late.WORK),
        WORK_CHANGED(FeedbackStopReason.WORK_CHANGED, Late.VERSION),
        UNVERIFIABLE(FeedbackStopReason.UNCORROBORATED, Late.VERSION),
        WORK_CLOSED(FeedbackStopReason.ITEM_CLOSED, Late.WORK),
        WORK_IS_DRAFT(FeedbackStopReason.ITEM_STATE_INELIGIBLE, Late.WORK),
        NO_COMMENTS_THERE(FeedbackStopReason.ITEM_STATE_INELIGIBLE, Late.TAKES_COMMENTS),
        SHARED_OFF(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED),
        RESTORE_HOLD(FeedbackStopReason.INSTANCE_SILENCED, Late.RESTORE_HOLD);

        private final FeedbackStopReason reason;
        private final @Nullable Late late;

        Stop(FeedbackStopReason reason) {
            this(reason, null);
        }

        Stop(FeedbackStopReason reason, @Nullable Late late) {
            this.reason = reason;
            this.late = late;
        }
    }

    /** What the reads find, and which of them were asked for. */
    private static final class Found implements MaySpeak.Reads {
        private final Set<Stop> stops;
        private final Set<Late> asked = EnumSet.noneOf(Late.class);
        private boolean refusedForNow;
        private MaySpeak.Work work;

        private Found(Set<Stop> stops) {
            this.stops = stops;
            var state = new HashMap<>(Map.of("state", stops.contains(Stop.WORK_CLOSED) ? "CLOSED" : "OPEN"));
            if (stops.contains(Stop.WORK_IS_DRAFT)) state.put("draftStatus", "DRAFT");
            work = stops.contains(Stop.WORK_UNREADABLE)
                    ? new MaySpeak.Work.Unavailable(FeedbackStopReason.CONSENT_WITHHELD)
                    : new MaySpeak.Work.Read(state);
        }

        @Override
        public boolean workspaceOff() {
            return read(Late.WORKSPACE_OFF, Stop.WORKSPACE_OFF);
        }

        @Override
        public boolean personRemoved() {
            return read(Late.PERSON_REMOVED, Stop.PERSON_REMOVED);
        }

        @Override
        public MaySpeak.Work work() {
            asked.add(Late.WORK);
            return work;
        }

        @Override
        public Currentness version() {
            asked.add(Late.VERSION);
            if (stops.contains(Stop.WORK_CHANGED)) return Currentness.STALE;
            return stops.contains(Stop.UNVERIFIABLE) ? Currentness.UNVERIFIABLE : Currentness.CURRENT;
        }

        @Override
        public boolean workRefusedForNow() {
            return refusedForNow;
        }

        @Override
        public boolean takesComments() {
            return !read(Late.TAKES_COMMENTS, Stop.NO_COMMENTS_THERE);
        }

        @Override
        public boolean restoreHold() {
            return read(Late.RESTORE_HOLD, Stop.RESTORE_HOLD);
        }

        private boolean read(Late fact, Stop stop) {
            asked.add(fact);
            return stops.contains(stop);
        }
    }

    @ParameterizedTest
    @EnumSource(Stop.class)
    void shouldGiveTheReasonOfTheFactThatIsTrue(Stop stop) {
        assertThat(refusal(EnumSet.of(stop))).isEqualTo(stop.reason);
    }

    @ParameterizedTest
    @MethodSource("neighbours")
    void shouldGiveTheFirstReasonWhenTwoFactsAreTrue(Stop first, Stop second) {
        assertThat(refusal(EnumSet.of(first, second))).isEqualTo(first.reason);
    }

    static Stream<Arguments> neighbours() {
        var stops = Stop.values();
        return IntStream.range(1, stops.length).mapToObj(next -> Arguments.of(stops[next - 1], stops[next]));
    }

    @Test
    void shouldLetFeedbackGoToTheWorkAfterEachReadWhenNothingStopsIt() {
        var found = new Found(Set.of());

        assertThat(MaySpeak.refusal(facts(GO, Set.of()), found)).isNull();
        assertThat(found.asked).isEqualTo(EnumSet.complementOf(EnumSet.of(Late.WORKSPACE_OFF)));
    }

    /** A late fact can cost a read. */
    @ParameterizedTest
    @EnumSource(Stop.class)
    void shouldAskForNoFactAfterTheFirstReason(Stop stop) {
        var found = new Found(EnumSet.of(stop));

        MaySpeak.refusal(facts(answer(EnumSet.of(stop)), EnumSet.of(stop)), found);

        // One read of the work answers for two stops, and the version is asked between them.
        var before = EnumSet.range(Stop.values()[0], stop).stream()
                .map(each -> each.late)
                .toList();
        assertThat(found.asked).allSatisfy(asked -> assertThat(before).contains(asked));
    }

    @ParameterizedTest
    @MethodSource("answers")
    void shouldGiveTheReasonOfTheAnswerForTheDeveloper(ServingAnswer answer, @Nullable FeedbackStopReason expected) {
        assertThat(MaySpeak.refusal(facts(answer, Set.of()), new Found(Set.of())))
                .isEqualTo(expected);
    }

    static Stream<Arguments> answers() {
        return Stream.of(
                Arguments.of(new ServingAnswer.Wait(WaitReason.PAUSED), FeedbackStopReason.WORKSPACE_DISABLED),
                Arguments.of(new ServingAnswer.Wait(WaitReason.CLOSING), FeedbackStopReason.WORKSPACE_DISABLED),
                Arguments.of(new ServingAnswer.Wait(WaitReason.BUSY), null),
                Arguments.of(new ServingAnswer.Ended(EndReason.WORKSPACE_GONE), FeedbackStopReason.WORKSPACE_DISABLED),
                Arguments.of(new ServingAnswer.Ended(EndReason.SWITCHED_OFF), FeedbackStopReason.WORKSPACE_DISABLED),
                Arguments.of(new ServingAnswer.Ended(EndReason.BOARD_REVIEWS_OFF), FeedbackStopReason.NO_AI),
                Arguments.of(new ServingAnswer.Ended(EndReason.NO_AI), FeedbackStopReason.NO_AI),
                Arguments.of(new ServingAnswer.Ended(EndReason.CHOOSE_FIRST), FeedbackStopReason.NO_AI),
                Arguments.of(new ServingAnswer.Ended(EndReason.PERSON_GONE), FeedbackStopReason.RECIPIENT_UNAVAILABLE),
                Arguments.of(new ServingAnswer.Ended(EndReason.NOT_ACTIVE), FeedbackStopReason.RECIPIENT_UNAVAILABLE),
                Arguments.of(new ServingAnswer.Ended(EndReason.NOT_A_MEMBER), FeedbackStopReason.OUTSIDE_CURRENT_SCOPE),
                Arguments.of(new ServingAnswer.Ended(EndReason.LEFT_SINCE), FeedbackStopReason.OUTSIDE_CURRENT_SCOPE),
                Arguments.of(
                        new ServingAnswer.Ended(EndReason.NOT_REVIEWED), FeedbackStopReason.OUTSIDE_CURRENT_SCOPE));
    }

    @Test
    void shouldNameWorkThatItsToolRefusesNowInsteadOfMissingProof() {
        var found = new Found(Set.of(Stop.UNVERIFIABLE));
        found.refusedForNow = true;

        assertThat(MaySpeak.refusal(facts(GO, Set.of()), found)).isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldNameMergedWorkBeforeADraft() {
        var found = new Found(Set.of());
        found.work = new MaySpeak.Work.Read(Map.of("state", "MERGED", "draftStatus", "DRAFT"));

        assertThat(MaySpeak.refusal(facts(GO, Set.of()), found)).isEqualTo(FeedbackStopReason.ITEM_MERGED);
    }

    @Test
    void shouldTreatAMissingReviewAsCancelledAndAMissingPolicyAsADisabledWorkspace() {
        var review = new MaySpeak.Review(ReviewStatus.COMPLETE, ReviewOrigin.REQUEST, GO);

        assertThat(MaySpeak.refusal(new MaySpeak.Facts(null, true, false, true, true, false), new Found(Set.of())))
                .isEqualTo(FeedbackStopReason.REVIEW_CANCELLED);
        assertThat(MaySpeak.refusal(new MaySpeak.Facts(review, false, true, false, false, false), new Found(Set.of())))
                .isEqualTo(FeedbackStopReason.WORKSPACE_DISABLED);
    }

    private static @Nullable FeedbackStopReason refusal(Set<Stop> stops) {
        return MaySpeak.refusal(facts(answer(stops), stops), new Found(stops));
    }

    private static ServingAnswer answer(Set<Stop> stops) {
        if (stops.contains(Stop.PERSON_BLOCKED)) return new ServingAnswer.Ended(EndReason.NOT_ACTIVE);
        return stops.contains(Stop.WORKSPACE_OFF) ? new ServingAnswer.Wait(WaitReason.PAUSED) : GO;
    }

    private static MaySpeak.Facts facts(ServingAnswer answer, Set<Stop> stops) {
        return new MaySpeak.Facts(
                new MaySpeak.Review(
                        stops.contains(Stop.REVIEW_CANCELLED) ? ReviewStatus.CANCELLED : ReviewStatus.COMPLETE,
                        stops.contains(Stop.BACKFILL) ? ReviewOrigin.BACKFILL : ReviewOrigin.REQUEST,
                        answer),
                true,
                stops.contains(Stop.SHARED_OFF_SINCE_REVIEW),
                !stops.contains(Stop.OUT_OF_SCOPE),
                !stops.contains(Stop.COMMENTS_OFF),
                stops.contains(Stop.SHARED_OFF));
    }
}
