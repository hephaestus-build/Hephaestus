package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.feedback.MaySpeak.LateFact;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.EndReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.PrivateReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

@Tag("unit")
class MaySpeakTest {
    private static final ServingAnswer GO = new ServingAnswer.Go(Set.of(DataHandlingTier.values()));

    /** Facts in the order of the refusals, each with its reason. The cases that are not here have their own tests. */
    private enum Stop {
        REVIEW_CANCELLED(FeedbackStopReason.REVIEW_CANCELLED),
        BACKFILL(FeedbackStopReason.BACKFILL_QUIET),
        WORKSPACE_OFF(FeedbackStopReason.WORKSPACE_DISABLED, LateFact.WORKSPACE_OFF),
        PAUSED_SINCE_REVIEW(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED),
        OUT_OF_SCOPE(FeedbackStopReason.OUTSIDE_CURRENT_SCOPE),
        PERSON_REMOVED(FeedbackStopReason.PERSON_SUPPRESSED, LateFact.PERSON_REMOVED),
        PERSON_BLOCKED(FeedbackStopReason.RECIPIENT_UNAVAILABLE),
        COMMENTS_OFF(FeedbackStopReason.DELIVERY_OFF),
        PRACTICE_STOPPED(FeedbackStopReason.PRACTICE_STOPPED, LateFact.PRACTICE_STOPPED),
        PRACTICE_OFF(FeedbackStopReason.FEEDBACK_OFF, LateFact.PRACTICE_OFF),
        PRACTICE_ON_REQUEST(FeedbackStopReason.FEEDBACK_ON_REQUEST, LateFact.PRACTICE_ON_REQUEST),
        WORK_COPY_OFF(FeedbackStopReason.WORK_COPY_OFF, LateFact.WORK_COPY_OFF),
        MARKED_INCORRECT(FeedbackStopReason.RESULT_MARKED_INCORRECT),
        WORK_UNREADABLE(FeedbackStopReason.CONSENT_WITHHELD),
        WORK_CHANGED(FeedbackStopReason.WORK_CHANGED),
        UNVERIFIABLE(FeedbackStopReason.UNCORROBORATED),
        WORK_CLOSED(FeedbackStopReason.ITEM_CLOSED),
        WORK_IS_DRAFT(FeedbackStopReason.ITEM_STATE_INELIGIBLE),
        WORK_STATE_NOT_ACCEPTED(FeedbackStopReason.ITEM_STATE_INELIGIBLE, LateFact.WORK_STATE_NOT_ACCEPTED),
        EVIDENCE_NOT_PERMITTED(FeedbackStopReason.EVIDENCE_NOT_PERMITTED),
        SENDING_PAUSED(FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED),
        SILENT_MODE(FeedbackStopReason.INSTANCE_SILENCED, LateFact.SILENT_MODE);

        private final FeedbackStopReason reason;
        private final @Nullable LateFact late;

        Stop(FeedbackStopReason reason) {
            this(reason, null);
        }

        Stop(FeedbackStopReason reason, @Nullable LateFact late) {
            this.reason = reason;
            this.late = late;
        }
    }

    @ParameterizedTest
    @EnumSource(Stop.class)
    void shouldGiveTheReasonOfTheFactThatIsTrue(Stop stop) {
        assertThat(onWork(EnumSet.of(stop))).isEqualTo(stop.reason);
    }

    @ParameterizedTest
    @MethodSource("neighbours")
    void shouldGiveTheFirstReasonWhenTwoFactsAreTrue(Stop first, Stop second) {
        assertThat(onWork(EnumSet.of(first, second))).isEqualTo(first.reason);
    }

    static Stream<Arguments> neighbours() {
        var stops = Stop.values();
        return IntStream.range(1, stops.length).mapToObj(next -> Arguments.of(stops[next - 1], stops[next]));
    }

    @ParameterizedTest
    @EnumSource(FeedbackDestination.class)
    void shouldLetFeedbackGoToEachDestinationWhenNothingStopsIt(FeedbackDestination destination) {
        assertThat(refusal(destination, GO, EnumSet.noneOf(Stop.class))).isNull();
    }

    /** A late fact can cost a read. */
    @ParameterizedTest
    @EnumSource(Stop.class)
    void shouldAskForNoFactAfterTheFirstReason(Stop stop) {
        var asked = EnumSet.noneOf(LateFact.class);

        MaySpeak.refusal(facts(FeedbackDestination.ON_WORK, answer(EnumSet.of(stop)), EnumSet.of(stop)), fact -> {
            asked.add(fact);
            return fact == stop.late;
        });

        assertThat(EnumSet.range(stop, Stop.SILENT_MODE))
                .filteredOn(each -> each != stop && each.late != null && asked.contains(each.late))
                .isEmpty();
    }

    @Test
    void shouldAskForEachLateFactThatCanStopFeedbackOnTheWorkWhenNothingStopsIt() {
        var asked = EnumSet.noneOf(LateFact.class);

        MaySpeak.refusal(facts(FeedbackDestination.ON_WORK, GO, EnumSet.noneOf(Stop.class)), fact -> !asked.add(fact));

        assertThat(asked)
                .isEqualTo(EnumSet.complementOf(EnumSet.of(LateFact.WORKSPACE_OFF, LateFact.WORK_REFUSED_FOR_NOW)));
    }

    @ParameterizedTest
    @MethodSource("answers")
    void shouldGiveTheReasonOfTheAnswerForTheDeveloper(ServingAnswer answer, @Nullable FeedbackStopReason expected) {
        assertThat(refusal(FeedbackDestination.ON_WORK, answer, EnumSet.noneOf(Stop.class)))
                .isEqualTo(expected);
    }

    static Stream<Arguments> answers() {
        return Stream.of(
                Arguments.of(new ServingAnswer.Wait(WaitReason.PAUSED), FeedbackStopReason.WORKSPACE_DISABLED),
                Arguments.of(new ServingAnswer.Wait(WaitReason.CLOSING), FeedbackStopReason.WORKSPACE_DISABLED),
                Arguments.of(new ServingAnswer.Wait(WaitReason.BUSY), null),
                Arguments.of(new ServingAnswer.Ended(EndReason.WORKSPACE_GONE), FeedbackStopReason.WORKSPACE_DISABLED),
                Arguments.of(new ServingAnswer.Ended(EndReason.SWITCHED_OFF), FeedbackStopReason.WORKSPACE_DISABLED),
                Arguments.of(new ServingAnswer.Ended(EndReason.TEAM_AI_OFF), FeedbackStopReason.NO_AI),
                Arguments.of(new ServingAnswer.Ended(EndReason.PERSON_GONE), FeedbackStopReason.RECIPIENT_UNAVAILABLE),
                Arguments.of(new ServingAnswer.Ended(EndReason.NOT_ACTIVE), FeedbackStopReason.RECIPIENT_UNAVAILABLE),
                Arguments.of(new ServingAnswer.Ended(EndReason.NOT_A_MEMBER), FeedbackStopReason.OUTSIDE_CURRENT_SCOPE),
                Arguments.of(
                        new ServingAnswer.Ended(EndReason.NOT_IN_THE_TEAM), FeedbackStopReason.OUTSIDE_CURRENT_SCOPE),
                Arguments.of(new ServingAnswer.Ended(EndReason.LEFT_SINCE), FeedbackStopReason.OUTSIDE_CURRENT_SCOPE),
                Arguments.of(
                        new ServingAnswer.Ended(EndReason.NOT_REVIEWED), FeedbackStopReason.OUTSIDE_CURRENT_SCOPE));
    }

    @ParameterizedTest
    @CsvSource({
        "CHOOSE_FIRST, ON_WORK, NO_AI",
        "CHOOSE_FIRST, PRACTICE_PAGE,",
        "CHOOSE_FIRST, CONVERSATION,",
        "NO_AI, ON_WORK, NO_AI",
        "NO_AI, PRACTICE_PAGE, NO_AI",
        "NO_AI, CONVERSATION, NO_AI"
    })
    void shouldKeepWhatOnlyTheDeveloperSeesWhenTheyHaveMadeNoChoice(
            PrivateReason reason, FeedbackDestination destination, @Nullable FeedbackStopReason expected) {
        var answer = new ServingAnswer.PrivateEnd(reason, Set.of(7L));

        assertThat(refusal(destination, answer, EnumSet.noneOf(Stop.class))).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
        "false, false, REVIEWED_VERSION_CHANGED",
        "true, false, WORK_CHANGED",
        "false, true, PRACTICE_CHANGED",
        "true, true, WORK_AND_PRACTICE_CHANGED"
    })
    void shouldNameWhatChangedSinceTheReview(boolean work, boolean practice, FeedbackStopReason expected) {
        var facts = with(new MaySpeak.Basis(true, work, practice, true), null);

        assertThat(MaySpeak.refusal(facts, fact -> false)).isEqualTo(expected);
    }

    @Test
    void shouldNameWorkThatItsToolRefusesNowInsteadOfMissingProof() {
        var facts = with(new MaySpeak.Basis(false, false, false, true), null);

        assertThat(MaySpeak.refusal(facts, fact -> fact == LateFact.WORK_REFUSED_FOR_NOW))
                .isEqualTo(FeedbackStopReason.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldNameMergedWorkBeforeADraft() {
        var merged = new MaySpeak.Work.Read(Map.of("state", "MERGED", "draftStatus", "DRAFT"));
        var facts = with(new MaySpeak.Basis(false, false, false, false), merged);

        assertThat(MaySpeak.refusal(facts, fact -> false)).isEqualTo(FeedbackStopReason.ITEM_MERGED);
    }

    @Test
    void shouldTreatAMissingReviewAsCancelledAndAMissingPolicyAsADisabledWorkspace() {
        var basis = new MaySpeak.Basis(false, false, false, false);
        var review = new MaySpeak.Review(ReviewStatus.COMPLETE, ReviewOrigin.REQUEST, GO);

        assertThat(MaySpeak.refusal(
                        new MaySpeak.Facts(
                                FeedbackDestination.ON_WORK,
                                null,
                                true,
                                false,
                                true,
                                true,
                                false,
                                basis,
                                null,
                                true,
                                false),
                        fact -> false))
                .isEqualTo(FeedbackStopReason.REVIEW_CANCELLED);
        assertThat(MaySpeak.refusal(
                        new MaySpeak.Facts(
                                FeedbackDestination.ON_WORK,
                                review,
                                false,
                                true,
                                false,
                                false,
                                false,
                                basis,
                                null,
                                true,
                                false),
                        fact -> false))
                .isEqualTo(FeedbackStopReason.WORKSPACE_DISABLED);
    }

    @ParameterizedTest
    @EnumSource(value = FeedbackDestination.class, names = "ON_WORK", mode = EnumSource.Mode.EXCLUDE)
    void shouldShowPrivateFeedbackInSilentMode(FeedbackDestination destination) {
        assertThat(refusal(destination, GO, EnumSet.of(Stop.SILENT_MODE))).isNull();
    }

    private static @Nullable FeedbackStopReason onWork(Set<Stop> stops) {
        return refusal(FeedbackDestination.ON_WORK, answer(stops), stops);
    }

    private static @Nullable FeedbackStopReason refusal(
            FeedbackDestination destination, ServingAnswer answer, Set<Stop> stops) {
        return MaySpeak.refusal(
                facts(destination, answer, stops), fact -> stops.stream().anyMatch(stop -> stop.late == fact));
    }

    private static ServingAnswer answer(Set<Stop> stops) {
        if (stops.contains(Stop.PERSON_BLOCKED)) return new ServingAnswer.Ended(EndReason.NOT_ACTIVE);
        return stops.contains(Stop.WORKSPACE_OFF) ? new ServingAnswer.Wait(WaitReason.PAUSED) : GO;
    }

    private static MaySpeak.Facts with(MaySpeak.Basis basis, MaySpeak.@Nullable Work work) {
        return new MaySpeak.Facts(
                FeedbackDestination.ON_WORK,
                new MaySpeak.Review(ReviewStatus.COMPLETE, ReviewOrigin.REQUEST, GO),
                true,
                false,
                true,
                true,
                false,
                basis,
                work,
                true,
                false);
    }

    private static MaySpeak.Facts facts(FeedbackDestination destination, ServingAnswer answer, Set<Stop> stops) {
        var state = new HashMap<>(Map.of("state", stops.contains(Stop.WORK_CLOSED) ? "CLOSED" : "OPEN"));
        if (stops.contains(Stop.WORK_IS_DRAFT)) state.put("draftStatus", "DRAFT");
        boolean changed = stops.contains(Stop.WORK_CHANGED);
        return new MaySpeak.Facts(
                destination,
                new MaySpeak.Review(
                        stops.contains(Stop.REVIEW_CANCELLED) ? ReviewStatus.CANCELLED : ReviewStatus.COMPLETE,
                        stops.contains(Stop.BACKFILL) ? ReviewOrigin.BACKFILL : ReviewOrigin.REQUEST,
                        answer),
                true,
                stops.contains(Stop.PAUSED_SINCE_REVIEW),
                !stops.contains(Stop.OUT_OF_SCOPE),
                !stops.contains(Stop.COMMENTS_OFF),
                stops.contains(Stop.MARKED_INCORRECT),
                new MaySpeak.Basis(changed, changed, false, stops.contains(Stop.UNVERIFIABLE)),
                stops.contains(Stop.WORK_UNREADABLE)
                        ? new MaySpeak.Work.Unavailable(FeedbackStopReason.CONSENT_WITHHELD)
                        : new MaySpeak.Work.Read(state),
                !stops.contains(Stop.EVIDENCE_NOT_PERMITTED),
                stops.contains(Stop.SENDING_PAUSED));
    }
}
